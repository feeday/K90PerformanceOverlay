package com.ppt.k90monitor;

import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static com.ppt.k90monitor.PanelCounters.Tick;
import static com.ppt.k90monitor.PanelRoot.KGSL;

/** One reader per device worker. Each frame belongs to the UI after publication. */
final class PanelReader {
    private final CpuDiagnostics diagnostics = new CpuDiagnostics();
    private final PanelCounters.Cpu proc = new PanelCounters.Cpu(), idle = new PanelCounters.Cpu();
    private PanelCounters.Cpu privileged = new PanelCounters.Cpu();
    private final PanelCounters.Disk disk = new PanelCounters.Disk();

    private String lastFpsPackage = "";
    private long lastFpsAt = Long.MIN_VALUE;
    private float lastFps = Float.NaN;
    private boolean lastUi;
    private PanelCounters.UiFrames previousUi;
    private float uiDelta = Float.NaN;

    static final class Frame {
        final MetricReader.Snapshot metrics;
        final Map<Integer, CpuDiagnostics.Core> cores = new TreeMap<>();
        final Map<Integer, Float> loads = new HashMap<>(), instructions = new HashMap<>();
        float ddrMHz = Float.NaN, fps = Float.NaN;
        String fpsHint = "—";
        boolean fpsHeld, uiFps;
        double readBps = Double.NaN, writeBps = Double.NaN;
        String storage = "I/O";
        Frame(MetricReader.Snapshot metrics) { this.metrics = metrics; }
    }

    static CpuDiagnostics.RootData rootData(PanelRoot.Sample extra) {
        if (extra == null) return null;
        CpuDiagnostics.RootData root = new CpuDiagnostics.RootData();
        root.at = extra.at;
        root.values.putAll(extra.nodes);
        root.state = "ROOT";
        return root;
    }

    Frame read(MetricReader reader, PanelRoot.Sample extra) {
        MetricReader.Snapshot s = reader.readPanelBase();
        Frame frame = new Frame(s);
        long now = SystemClock.elapsedRealtime();
        CpuDiagnostics.RootData root = null;
        if (extra != null && extra.fresh(now)) {
            root = rootData(extra);
            frame.instructions.putAll(extra.inst);
            supplement(s, root.values);
        } else {
            extra = null;
            privileged = new PanelCounters.Cpu();
        }
        readFps(frame, extra, now);
        CpuDiagnostics.Reading hw = diagnostics.sample(false, root);
        for (CpuDiagnostics.Core core : hw.cores) frame.cores.put(core.id, core);
        sampleCpu(frame, hw.cores, extra, now, reader);
        for (String node : new String[]{PanelRoot.DMC, PanelRoot.MCCC}) {
            long hz = PanelCounters.number(CpuDiagnostics.value(node, root));
            if (hz >= 1_000_000L && hz <= 20_000_000_000L) {
                frame.ddrMHz = hz / 1_000_000f;
                break;
            }
        }
        sampleDisk(frame, extra, now);
        s.setFrequency(hw);
        return frame;
    }

    void readFps(Frame frame, PanelRoot.Sample extra, long now) {
        if (extra == null || !extra.fresh(now) || !extra.foreground.equals(lastFpsPackage)
                || extra.foreground.isEmpty()) {
            lastFps = uiDelta = Float.NaN;
            lastFpsAt = Long.MIN_VALUE;
            lastFpsPackage = "";
            previousUi = null;
        }
        if (extra == null || !extra.fresh(now)) return;
        frame.fpsHint = extra.fpsHint;
        lastFpsPackage = extra.foreground;
        if (previousUi != extra.ui) {
            uiDelta = extra.ui.delta(previousUi);
            previousUi = extra.ui;
        }
        float ui = Float.isFinite(extra.uiRate) ? extra.uiRate : uiDelta;
        if (Float.isFinite(extra.fps) && now >= extra.fpsAt && now - extra.fpsAt <= 3500) {
            lastFps = frame.fps = extra.fps;
            lastFpsAt = extra.fpsAt;
            lastUi = false;
        } else if (!extra.foreground.isEmpty() && Float.isFinite(ui)) {
            lastFps = frame.fps = ui;
            lastFpsAt = extra.at;
            lastUi = frame.uiFps = true;
        } else if (Float.isFinite(lastFps) && now >= lastFpsAt && now - lastFpsAt <= 4000) {
            frame.fps = lastFps;
            frame.uiFps = lastUi;
            frame.fpsHeld = true;
        }
        if (Float.isFinite(frame.fps) && now - lastFpsAt > 2500) frame.fpsHeld = true;
    }

    private static void supplement(MetricReader.Snapshot s, Map<String, String> values) {
        if (!Float.isFinite(s.gpuUsage)) {
            for (String suffix : new String[]{"/gpu_busy_percentage", "/devfreq/gpu_load", "/gpu_load",
                    "/gpubusy", "/devfreq/gpubusy"}) {
                String raw = values.get(KGSL + suffix);
                if (raw == null) continue;
                if (suffix.endsWith("gpubusy")) s.gpuUsage = PanelCounters.gpuPair(raw);
                else {
                    try {
                        float pct = Float.parseFloat(raw.split("[%\\s@]", 2)[0]);
                        if (pct >= 0 && pct <= 100) s.gpuUsage = pct;
                    } catch (NumberFormatException ignored) { }
                }
                if (Float.isFinite(s.gpuUsage)) break;
            }
        }
        if (!Float.isFinite(s.gpuFreqMHz)) {
            for (String suffix : new String[]{"/devfreq/cur_freq", "/gpuclk", "/clock_mhz"}) {
                long raw = PanelCounters.number(values.getOrDefault(KGSL + suffix, ""));
                float mhz = MetricReader.normalizeFrequencyMHz(raw, suffix);
                if (mhz > 0 && mhz <= 5000) { s.gpuFreqMHz = mhz; break; }
            }
        }
        String bat = "/sys/class/power_supply/battery/";
        if (!Float.isFinite(s.volts)) {
            long uv = PanelCounters.number(values.getOrDefault(bat + "voltage_now", ""));
            if (uv >= 2_000_000 && uv <= 12_000_000) s.volts = uv / 1_000_000f;
        }
        if (s.microamps == Integer.MIN_VALUE) {
            try { s.microamps = Long.parseLong(values.getOrDefault(bat + "current_now", "")); }
            catch (NumberFormatException ignored) { }
        }
    }

    private void sampleCpu(Frame frame, List<CpuDiagnostics.Core> cores, PanelRoot.Sample extra,
                           long now, MetricReader reader) {
        Map<Integer, Tick> ticks = new HashMap<>();
        try (BufferedReader in = new BufferedReader(new FileReader("/proc/stat"))) {
            String line;
            while ((line = in.readLine()) != null && line.startsWith("cpu"))
                PanelCounters.addCpu(ticks, line);
        } catch (IOException | SecurityException ignored) { }
        frame.loads.putAll(proc.sample(ticks, now));
        if (extra != null) {
            privileged.sample(extra.cpu, extra.at).forEach(frame.loads::putIfAbsent);
            for (int id : extra.cpu.keySet()) if (id >= 0) frame.cores.computeIfAbsent(id, CpuDiagnostics.Core::new);
        }
        for (int id : ticks.keySet()) if (id >= 0) frame.cores.computeIfAbsent(id, CpuDiagnostics.Core::new);
        if (!frame.loads.containsKey(-1) || frame.loads.size() <= cores.size()) {
            Map<Integer, Tick> perCore = new HashMap<>();
            for (CpuDiagnostics.Core core : cores) {
                if ("0".equals(core.online)) continue;
                long time = idleUs(core.id);
                if (time >= 0) perCore.put(core.id, new Tick(now * 1000, time));
            }
            idle.sample(perCore, now).forEach(frame.loads::putIfAbsent);
        }
        Float total = frame.loads.remove(-1);
        if (total != null) {
            frame.metrics.cpuUsage = total;
        } else {
            int online = 0, available = 0;
            float sum = 0;
            for (CpuDiagnostics.Core core : frame.cores.values()) {
                if ("0".equals(core.online)) continue;
                online++;
                Float load = frame.loads.get(core.id);
                if (load != null) { sum += load; available++; }
            }
            if (available > 0 && available == online) frame.metrics.cpuUsage = sum / available;
            else if (ticks.isEmpty() && (extra == null || extra.cpu.isEmpty()))
                frame.metrics.cpuUsage = reader.readCpuUsageFromTop();
        }
    }

    private static long idleUs(int id) {
        File dir = new File(CpuDiagnostics.CPU + "/cpu" + id + "/cpuidle");
        File[] states = dir.listFiles((d, name) -> name.startsWith("state"));
        if (states == null || states.length == 0) return -1;
        long sum = 0;
        for (File state : states) {
            long us = PanelCounters.number(CpuDiagnostics.read(state.getAbsolutePath() + "/time"));
            if (us < 0 || Long.MAX_VALUE - sum < us) return -1;
            sum += us;
        }
        return sum;
    }

    private void sampleDisk(Frame frame, PanelRoot.Sample extra, long now) {
        // Read one whole device. Counting its partitions or dm aliases too would duplicate I/O.
        for (String name : new String[]{"sda", "mmcblk0"}) {
            String path = "/sys/block/" + name + "/stat";
            String line = CpuDiagnostics.read(path);
            long at = now;
            if (line.isEmpty() && extra != null) {
                line = extra.nodes.getOrDefault(path, "");
                at = extra.at;
            }
            if (line.isEmpty()) continue;
            disk.sample(name, line, at);
            frame.readBps = disk.readBps;
            frame.writeBps = disk.writeBps;
            if (name.equals("sda")) {
                String host = "/sys/class/scsi_host/host0/proc_name";
                String driver = CpuDiagnostics.read(host);
                if (driver.isEmpty() && extra != null) driver = extra.nodes.getOrDefault(host, "");
                if (driver.toLowerCase(Locale.ROOT).contains("ufs")) frame.storage = "UFS";
            }
            return;
        }
    }
}
