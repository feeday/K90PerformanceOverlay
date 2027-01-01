package com.ppt.k90monitor;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MetricReader {
    private final Context context;
    private final CpuDiagnostics cpuDiagnostics = new CpuDiagnostics();

    private long lastCpuTotal = -1;
    private long lastCpuIdle = -1;
    private long lastCpuIdleStateUs = -1;
    private long lastCpuIdleWallUs = -1;
    private int lastCpuIdleCoreCount = -1;
    private String lastCpuIdleCoreIds = "";

    private long lastGpuBusy = -1;
    private long lastGpuTotal = -1;

    private static final Pattern FIRST_NUMBER = Pattern.compile("[-+]?[0-9]*\\.?[0-9]+");
    private static final Pattern TOP_IDLE = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)%\\s*(?:idle|idl)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TOP_TOTAL = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)%\\s*cpu", Pattern.CASE_INSENSITIVE);

    public MetricReader(Context context) {
        this.context = context.getApplicationContext();
    }

    Snapshot read(boolean compact) {
        Snapshot s = new Snapshot();
        if (!compact) {
            s.cpuUsage = readCpuUsage();
            readMemory(s);
        }
        readBattery(s);
        s.setFrequency(cpuDiagnostics.sample(false, null));
        return s;
    }

    // Keep all thermal zones in one snapshot, independent of frequency, battery
    // service calls and slow load fallbacks such as top.
    Snapshot readTemperatures(PanelRoot.Sample extra) {
        Snapshot s = new Snapshot();
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        CpuDiagnostics.readZones(hw, true, PanelReader.rootData(extra));
        s.addHardware(hw, OverlayMonitorService.temperatureMode(
                context.getSharedPreferences(OverlayMonitorService.PREFS, Context.MODE_PRIVATE)));
        return s;
    }

    static PanelCounters.Flow batteryFlow(int status, int plugged) {
        // Unplugging can reach the battery broadcast before STATUS changes.
        if (plugged == 0 || status == BatteryManager.BATTERY_STATUS_DISCHARGING)
            return PanelCounters.Flow.DISCHARGING;
        if (status == BatteryManager.BATTERY_STATUS_CHARGING) return PanelCounters.Flow.CHARGING;
        // A cable alone does not establish that energy is entering the battery.
        return PanelCounters.Flow.UNKNOWN;
    }

    // PanelReader supplies clock, load and I/O counters for the dashboard.
    Snapshot readPanelBase() {
        Snapshot s = new Snapshot();
        readMemory(s);
        s.gpuUsage = readGpuUsage();
        s.gpuFreqMHz = readGpuFreqMHz();
        readBattery(s);
        return s;
    }

    // Compact, full and dashboard modes share one battery broadcast per sample.
    private void readBattery(Snapshot s) {
        try {
            Intent i = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i != null) {
                s.flow = batteryFlow(i.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
                        i.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1));
                int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0 && level <= scale) s.batteryLevel = level * 100f / scale;
                int tenth = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                if (tenth != Integer.MIN_VALUE) s.batteryTempC = tenth / 10f;
                int mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
                if (mv >= 2000 && mv <= 12000) s.volts = mv / 1000f;
            }
            BatteryManager manager = context.getSystemService(BatteryManager.class);
            if (manager != null) s.microamps = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        } catch (RuntimeException ignored) { }
    }

    // CPU usage fallback order:
    // 1) /proc/stat delta
    // 2) per-core cpuidle cumulative time delta
    // 3) Android toybox top summary
    private float readCpuUsage() {
        float v = readCpuUsageFromProcStat();
        if (!Float.isNaN(v)) return v;

        v = readCpuUsageFromCpuIdle();
        if (!Float.isNaN(v)) return v;

        return readCpuUsageFromTop();
    }

    // Pressure sampler never waits on a subprocess on its safety loop.
    float readCpuUsageForTest() {
        float v = readCpuUsageFromProcStat();
        return Float.isFinite(v) ? v : readCpuUsageFromCpuIdle();
    }

    private float readCpuUsageFromProcStat() {
        String line = readFirstLine("/proc/stat");
        if (line == null || !line.startsWith("cpu ")) return Float.NaN;
        try {
            String[] p = line.trim().split("\\s+");
            long user = parseLong(p, 1), nice = parseLong(p, 2), system = parseLong(p, 3);
            long idle = parseLong(p, 4), iowait = parseLong(p, 5), irq = parseLong(p, 6);
            long softirq = parseLong(p, 7), steal = parseLong(p, 8);
            long idleAll = idle + iowait;
            long total = user + nice + system + idle + iowait + irq + softirq + steal;
            float result = Float.NaN;
            if (lastCpuTotal >= 0 && total > lastCpuTotal) {
                long dt = total - lastCpuTotal;
                long di = idleAll - lastCpuIdle;
                if (dt > 0 && di >= 0 && di <= dt) result = 100f * (dt - di) / (float) dt;
            }
            lastCpuTotal = total;
            lastCpuIdle = idleAll;
            return result;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    private float readCpuUsageFromCpuIdle() {
        try {
            File root = new File("/sys/devices/system/cpu");
            File[] cpus = root.listFiles((dir, name) -> name.matches("cpu\\d+"));
            if (cpus == null) return Float.NaN;

            long idleUs = 0;
            int sampledCores = 0;
            java.util.TreeSet<String> sampledIds = new java.util.TreeSet<>();
            for (File cpu : cpus) {
                long online = readLong(cpu.getAbsolutePath() + "/online");
                if (online == 0) continue;

                File cpuidle = new File(cpu, "cpuidle");
                File[] states = cpuidle.listFiles((dir, name) -> name.startsWith("state"));
                if (states == null || states.length == 0) return Float.NaN;

                long coreIdleUs = 0;
                boolean got = false;
                for (File state : states) {
                    long t = readLong(state.getAbsolutePath() + "/time");
                    if (t >= 0) {
                        coreIdleUs += t;
                        got = true;
                    } else { return Float.NaN; }
                }
                if (got) {
                    idleUs += coreIdleUs;
                    sampledCores++;
                    sampledIds.add(cpu.getName());
                } else { return Float.NaN; }
            }

            if (sampledCores == 0) return Float.NaN;
            long wallUs = SystemClock.elapsedRealtimeNanos() / 1000L;
            float result = Float.NaN;

            if (lastCpuIdleStateUs >= 0 && lastCpuIdleWallUs >= 0 &&
                    lastCpuIdleCoreCount == sampledCores && lastCpuIdleCoreIds.equals(sampledIds.toString()) && wallUs > lastCpuIdleWallUs) {
                long idleDelta = idleUs - lastCpuIdleStateUs;
                long wallDelta = wallUs - lastCpuIdleWallUs;
                long capacity = wallDelta * sampledCores;
                if (idleDelta >= 0 && capacity > 0 && idleDelta <= capacity) {
                    result = clamp(100f * (1f - idleDelta / (float) capacity));
                }
            }

            lastCpuIdleStateUs = idleUs;
            lastCpuIdleWallUs = wallUs;
            lastCpuIdleCoreCount = sampledCores;
            lastCpuIdleCoreIds = sampledIds.toString();
            return result;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    float readCpuUsageFromTop() {
        String[][] commands = {
                {"top", "-b", "-n", "1", "-m", "1"},
                {"top", "-n", "1", "-m", "1"}
        };
        for (String[] cmd : commands) {
            Process process = null;
            try {
                process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
                boolean done = process.waitFor(900, TimeUnit.MILLISECONDS);
                if (!done) {
                    process.destroyForcibly();
                    continue;
                }
                try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String low = line.toLowerCase(Locale.US);
                        if (!low.contains("cpu") || (!low.contains("idle") && !low.contains("idl"))) continue;
                        Matcher idleMatcher = TOP_IDLE.matcher(low);
                        if (!idleMatcher.find()) continue;
                        float idle = Float.parseFloat(idleMatcher.group(1));
                        Matcher totalMatcher = TOP_TOTAL.matcher(low);
                        if (totalMatcher.find()) {
                            float total = Float.parseFloat(totalMatcher.group(1));
                            if (total > 0f) return clamp(100f * (total - idle) / total);
                        }
                        if (idle >= 0f && idle <= 100f) return 100f - idle;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (process != null) {
                    try { process.destroy(); } catch (Throwable ignored) { }
                }
            }
        }
        return Float.NaN;
    }

    private float readGpuUsage() {
        // Direct Qualcomm percentage nodes.
        String[] percentPaths = {
                "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
                "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
                "/sys/class/kgsl/kgsl-3d0/gpu_load",
                "/sys/class/kgsl/kgsl-3d0/devfreq/load",
                "/sys/devices/platform/soc/3d00000.qcom,kgsl-3d0/kgsl/kgsl-3d0/gpu_busy_percentage"
        };
        for (String path : percentPaths) {
            float v = readPercent(path);
            if (!Float.isNaN(v)) return v;
        }

        // Qualcomm gpubusy commonly exposes: busy total.
        float v = readGpuBusyPair("/sys/class/kgsl/kgsl-3d0/gpubusy");
        if (!Float.isNaN(v)) return v;
        v = readGpuBusyPair("/sys/class/kgsl/kgsl-3d0/devfreq/gpubusy");
        if (!Float.isNaN(v)) return v;

        // Discover renamed devfreq GPU nodes instead of assuming a SoC address.
        File root = new File("/sys/class/devfreq");
        File[] entries = root.listFiles();
        if (entries != null) {
            for (File e : entries) {
                if (!isGpuDevfreq(e)) continue;
                String base = e.getAbsolutePath();
                String[] names = {"gpu_load", "load", "busy_percent", "utilization", "gpu_busy_percentage"};
                for (String name : names) {
                    v = readPercent(base + "/" + name);
                    if (!Float.isNaN(v)) return v;
                }
                v = readGpuBusyTimes(base + "/busy_time", base + "/total_time");
                if (!Float.isNaN(v)) return v;
            }
        }
        return Float.NaN;
    }

    private float readGpuFreqMHz() {
        String[] paths = {
                "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq",
                "/sys/class/kgsl/kgsl-3d0/clock_mhz",
                "/sys/class/kgsl/kgsl-3d0/gpuclk",
                "/sys/class/devfreq/3d00000.qcom,kgsl-3d0/cur_freq"
        };
        for (String path : paths) {
            long raw = readLong(path);
            float mhz = normalizeFrequencyMHz(raw, path);
            if (!Float.isNaN(mhz) && mhz > 0) return mhz;
        }

        File devfreq = new File("/sys/class/devfreq");
        File[] entries = devfreq.listFiles();
        if (entries != null) {
            for (File e : entries) {
                if (!isGpuDevfreq(e)) continue;
                String base = e.getAbsolutePath();
                String[] names = {"cur_freq", "gpuclk", "clock_mhz"};
                for (String name : names) {
                    String path = base + "/" + name;
                    float mhz = normalizeFrequencyMHz(readLong(path), path);
                    if (!Float.isNaN(mhz) && mhz > 0) return mhz;
                }
            }
        }
        return Float.NaN;
    }

    private boolean isGpuDevfreq(File e) {
        try {
            String name = readFirstLine(e.getAbsolutePath() + "/name");
            String text = e.getName() + " " + (name == null ? "" : name) + " " + e.getCanonicalPath();
            String low = text.toLowerCase(Locale.US);
            if (low.contains("busmon") || low.contains("memlat") || low.contains("bwmon") || low.contains("ddr")) {
                return false;
            }
            return low.contains("kgsl") || low.contains("gpu") || low.contains("3d0");
        } catch (Throwable ignored) {
            String low = e.getName().toLowerCase(Locale.US);
            return (low.contains("kgsl") || low.contains("gpu") || low.contains("3d0")) && !low.contains("busmon");
        }
    }

    private float readPercent(String path) {
        String s = readFirstLine(path);
        if (s == null) return Float.NaN;
        Matcher m = FIRST_NUMBER.matcher(s.replace(',', '.'));
        if (!m.find()) return Float.NaN;
        try {
            float v = Float.parseFloat(m.group());
            return (v >= 0f && v <= 100f) ? clamp(v) : Float.NaN;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    private float readGpuBusyPair(String path) {
        String s = readFirstLine(path);
        if (s == null) return Float.NaN;
        return PanelCounters.gpuPair(s);
    }

    private float readGpuBusyTimes(String busyPath, String totalPath) {
        long busy = readLong(busyPath);
        long total = readLong(totalPath);
        if (busy < 0 || total <= 0) return Float.NaN;
        return calculateGpuBusy(busy, total);
    }

    private float calculateGpuBusy(long busy, long total) {
        if (busy < 0 || total <= 0 || busy > total) return Float.NaN;
        float result;
        if (lastGpuBusy >= 0 && lastGpuTotal >= 0 && busy >= lastGpuBusy && total > lastGpuTotal) {
            long db = busy - lastGpuBusy;
            long dt = total - lastGpuTotal;
            result = dt > 0 ? clamp(100f * db / (float) dt) : Float.NaN;
        } else {
            result = clamp(100f * busy / (float) total);
        }
        lastGpuBusy = busy;
        lastGpuTotal = total;
        return result;
    }

    static float normalizeFrequencyMHz(long raw, String path) {
        if (raw == Long.MIN_VALUE || raw <= 0) return Float.NaN;
        String low = path.toLowerCase(Locale.US);
        if (low.contains("clock_mhz")) return raw;
        if (raw >= 10_000_000L) return raw / 1_000_000f; // Hz
        if (raw >= 10_000L) return raw / 1000f;          // kHz
        return raw;                                      // MHz
    }

    private void readMemory(Snapshot s) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            s.memTotalBytes = mi.totalMem;
            s.memAvailBytes = mi.availMem;
            s.memUsedBytes = Math.max(0, mi.totalMem - mi.availMem);
            s.memUsage = mi.totalMem > 0 ? 100f * s.memUsedBytes / (float) mi.totalMem : Float.NaN;
        } catch (Throwable ignored) {
            s.memUsage = Float.NaN;
        }
    }

    float readBatteryTemp() {
        try {
            Intent i = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (i == null) return Float.NaN;
            int tenth = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
            return tenth == Integer.MIN_VALUE ? Float.NaN : tenth / 10f;
        } catch (Throwable ignored) {
            return Float.NaN;
        }
    }

    private static String readFirstLine(String path) {
        try (BufferedReader br = new BufferedReader(new FileReader(path))) {
            return br.readLine();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static long readLong(String path) {
        String s = readFirstLine(path);
        if (s == null) return Long.MIN_VALUE;
        Matcher m = FIRST_NUMBER.matcher(s);
        if (!m.find()) return Long.MIN_VALUE;
        try { return Long.parseLong(m.group().split("\\.")[0]); }
        catch (Throwable ignored) { return Long.MIN_VALUE; }
    }

    private static long parseLong(String[] p, int i) {
        if (i >= p.length) return 0;
        try { return Long.parseLong(p[i]); } catch (Throwable ignored) { return 0; }
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(100f, v));
    }

    public static class Snapshot {
        public float cpuUsage = Float.NaN;
        public float cpuFreqMHz = Float.NaN;
        public float cpuTempC = Float.NaN;
        CpuTemperature cpuSensors;
        public float gpuUsage = Float.NaN;
        public float gpuFreqMHz = Float.NaN;
        public float gpuTempC = Float.NaN;
        public float memUsage = Float.NaN;
        public long memTotalBytes;
        public long memAvailBytes;
        public long memUsedBytes;
        public float batteryTempC = Float.NaN;
        float batteryLevel = Float.NaN, volts = Float.NaN;
        long microamps = Integer.MIN_VALUE;
        PanelCounters.Flow flow = PanelCounters.Flow.UNKNOWN;
        float ddrC = Float.NaN;

        String powerText() {
            float value = PanelCounters.power(volts, microamps, flow);
            if (!Float.isFinite(value)) return "—";
            return Math.abs(value) < .005f ? "0.00" : String.format(Locale.US, "%+.2f", value);
        }

        void setFrequency(CpuDiagnostics.Reading hw) {
            long peak = hw.peak();
            cpuFreqMHz = peak > 0 ? peak / 1000f : Float.NaN;
        }

        // Called only on the UI thread after the performance snapshot has been handed off.
        void applyTemperatures(Snapshot scan) {
            cpuSensors = scan == null ? null : scan.cpuSensors;
            cpuTempC = scan == null ? Float.NaN : scan.cpuTempC;
            gpuTempC = scan == null ? Float.NaN : scan.gpuTempC;
            ddrC = scan == null ? Float.NaN : scan.ddrC;
        }

        // Keep exactly one reading per component, even with many CPU thermal zones.
        void addHardware(CpuDiagnostics.Reading hw, String mode) {
            cpuSensors = new CpuTemperature(hw, mode);
            cpuTempC = cpuSensors.selected == null ? Float.NaN : cpuSensors.selected.temp;
            gpuTempC = ddrC = Float.NaN;
            for (CpuDiagnostics.Zone z : hw.zones) {
                if (!Float.isFinite(z.temp)) continue;
                String name = z.type.toLowerCase(Locale.ROOT);
                if (name.contains("gpu")) gpuTempC = hotter(gpuTempC, z.temp);
                else if (name.contains("ddr") || name.contains("dram")) ddrC = hotter(ddrC, z.temp);
            }
        }

        private static float hotter(float prior, float value) {
            return Float.isFinite(prior) ? Math.max(prior, value) : value;
        }
    }
}
