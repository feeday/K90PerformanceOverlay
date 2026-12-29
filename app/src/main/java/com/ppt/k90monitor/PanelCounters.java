package com.ppt.k90monitor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Counter math independent of Android. Unknown values never become idle/zero readings. */
final class PanelCounters {
    private static final long GAP_MS = 5500;
    private static final Pattern INST = Pattern.compile(
            "^\\s*(\\d+)\\s+([\\d,]+)\\s+instructions(?:\\s+.*)?$");
    private static final Pattern DURATION = Pattern.compile("Total test time:\\s*([\\d.]+)\\s+seconds");

    static final class Tick {
        final long total, idle;
        Tick(long total, long idle) { this.total = total; this.idle = idle; }

        static Tick proc(String line) {
            String[] t = line.trim().split("\\s+");
            if (t.length < 5 || !t[0].matches("cpu[0-9]*")) return null;
            long sum = 0, idle = 0;
            // guest and guest_nice are already included in user and nice.
            for (int i = 1; i <= 8 && i < t.length; ++i) {
                long n = number(t[i]);
                if (n < 0 || Long.MAX_VALUE - sum < n) return null;
                sum += n;
                if (i == 4 || i == 5) idle += n;
            }
            return new Tick(sum, idle);
        }

        float usage(Tick prev) {
            if (prev == null || total <= prev.total || idle < prev.idle) return Float.NaN;
            long dt = total - prev.total, di = idle - prev.idle;
            return di > dt ? Float.NaN : (dt - di) * 100f / dt;
        }
    }

    // One history per source: proc jiffies, idle microseconds and root snapshots
    // must never be subtracted from each other, even when permissions change.
    static final class Cpu {
        private Map<Integer, Tick> previous = new HashMap<>();
        private Map<Integer, Float> rates = new HashMap<>();
        private long at = -1;

        Map<Integer, Float> sample(Map<Integer, Tick> current, long now) {
            if (now == at) return rates;
            rates = new HashMap<>();
            if (at >= 0 && now > at && now - at <= GAP_MS) {
                for (Map.Entry<Integer, Tick> row : current.entrySet()) {
                    int key = row.getKey();
                    float percent = row.getValue().usage(previous.get(key));
                    if (Float.isFinite(percent)) rates.put(key, percent);
                }
            }
            previous = current;
            at = now;
            return rates;
        }
    }

    static final class Disk {
        private long read = -1, written = -1, at = -1;
        private String device = "";
        double readBps = Double.NaN, writeBps = Double.NaN;

        void sample(String path, String line, long now) {
            if (at == now && device.equals(path)) return;
            String[] fields = line.trim().split("\\s+");
            long r = fields.length >= 7 ? number(fields[2]) : -1;
            long w = fields.length >= 7 ? number(fields[6]) : -1;
            long ms = now - at;
            readBps = writeBps = Double.NaN;
            if (ms > 0 && ms <= GAP_MS && device.equals(path)
                    && read >= 0 && written >= 0 && r >= read && w >= written) {
                // Linux block stat sectors are 512 bytes regardless of the physical sector size.
                readBps = (r - read) * 512000.0 / ms;
                writeBps = (w - written) * 512000.0 / ms;
            }
            at = now;
            read = r;
            written = w;
            device = path;
        }
    }

    static long number(String text) {
        try { return Long.parseLong(text.trim()); }
        catch (NumberFormatException e) { return -1; }
    }

    static void addCpu(Map<Integer, Tick> samples, String line) {
        Tick tick = Tick.proc(line);
        if (tick == null) return;
        String cpu = line.trim().split("\\s+", 2)[0];
        long id = cpu.equals("cpu") ? -1 : number(cpu.substring(3));
        if (id >= -1 && id < 1024) samples.put((int) id, tick);
    }

    static float gpuPair(String raw) {
        String[] v = raw.trim().split("\\s+");
        if (v.length != 2) return Float.NaN;
        long busy = number(v[0]), total = number(v[1]);
        // KGSL gpubusy is an interval pair, not two monotonic counters.
        return busy >= 0 && busy <= total && total > 0 ? 100f * busy / total : Float.NaN;
    }

    enum Flow { CHARGING, DISCHARGING, UNKNOWN }

    // Android and vendor sysfs may disagree on current polarity. Establish the
    // direction separately, after validating the raw current (including MIN_VALUE).
    static float power(float volts, long microamps, Flow flow) {
        if (!(volts >= 2 && volts <= 12) || microamps < -50_000_000L || microamps > 50_000_000L)
            return Float.NaN;
        if (microamps == 0) return 0;
        float magnitude = volts * Math.abs(microamps) / 1_000_000f;
        if (flow == Flow.CHARGING) return magnitude;
        if (flow == Flow.DISCHARGING) return -magnitude;
        return Float.NaN;
    }

    /** SurfaceFlinger latency triplets contain desired, actual present, ready (CLOCK_MONOTONIC ns). */
    static float frameRate(List<String> lines, long nowNs) {
        TreeSet<Long> actual = new TreeSet<>();
        for (String line : lines) {
            String[] t = line.trim().split("\\s+");
            if (t.length != 3) continue;
            long ns = number(t[1]);
            if (ns > 0 && ns <= nowNs && nowNs - ns <= 1_500_000_000L) actual.add(ns);
        }
        return recentRate(actual, nowNs);
    }

    private static float recentRate(TreeSet<Long> actual, long nowNs) {
        if (actual.size() < 3 || nowNs - actual.last() > 550_000_000L) return Float.NaN;
        long newest = actual.last(), oldest = newest;
        int intervals = 0;
        for (long ts : actual.descendingSet()) {
            if (newest - ts > 1_000_000_000L || oldest - ts > 500_000_000L) break;
            if (ts < oldest) intervals++;
            oldest = ts;
        }
        if (intervals < 2 || newest - oldest < 80_000_000L) return Float.NaN;
        float fps = intervals * 1_000_000_000f / (newest - oldest);
        return fps <= 500 ? fps : Float.NaN;
    }

    /** UI frames from one foreground process. CSV columns and window boundaries vary by ROM. */
    static final class UiFrames {
        private static final Pattern PID = Pattern.compile("Graphics info for pid ([0-9]+) \\[([^]]+)]");
        private static final Pattern SINCE = Pattern.compile("Stats since:\\s*([0-9]+)");
        private static final Pattern TOTAL = Pattern.compile("Total frames rendered:\\s*([0-9]+)");
        private final TreeSet<Long> presents = new TreeSet<>(), completed = new TreeSet<>();
        private int flags = -1, display = -1, done = -1;
        private long newest, pid = -1, since = -1, total = -1;
        private boolean selected = true;
        private float best = Float.NaN;
        private final long endNs;

        UiFrames(long endNs) { this.endNs = endNs; }

        void add(String line, String pkg) {
            String data = line.trim();
            if (data.startsWith("** Graphics info for pid ")) {
                flush();
                Matcher match = PID.matcher(data);
                selected = match.find() && pkg.equals(match.group(2));
                if (selected) pid = number(match.group(1));
                return;
            }
            if (!selected) return;
            if (data.startsWith("Total frames rendered:")) {
                Matcher match = TOTAL.matcher(data);
                if (match.find()) total = number(match.group(1));
            } else if (data.startsWith("Stats since:")) {
                Matcher match = SINCE.matcher(data);
                if (match.find()) since = number(match.group(1));
            } else if (data.startsWith("---PROFILEDATA---")) {
                flush();
            } else if (data.startsWith("Flags,")) {
                flush();
                String[] columns = data.split(",");
                for (int i = 0; i < columns.length; i++) {
                    switch (columns[i].trim()) {
                        case "Flags": flags = i; break;
                        case "DisplayPresentTime": display = i; break;
                        case "FrameCompleted": done = i; break;
                    }
                }
            } else if (flags >= 0) {
                String[] t = data.split(",");
                if (flags >= t.length || number(t[flags]) != 0) return;
                collect(t, display, presents);
                collect(t, done, completed);
            }
        }

        private void collect(String[] t, int pos, TreeSet<Long> target) {
            if (pos < 0 || pos >= t.length) return;
            long ns = number(t[pos]);
            if (ns > 0 && ns <= endNs && endNs - ns <= 1_500_000_000L) target.add(ns);
        }

        private void flush() {
            // Windows may render simultaneously. Never interleave their timestamp histories.
            TreeSet<Long> values = presents;
            float rate = recentRate(values, endNs);
            if (!Float.isFinite(rate)) {
                values = completed;
                rate = recentRate(values, endNs);
            }
            if (Float.isFinite(rate) && values.last() > newest) {
                best = rate;
                newest = values.last();
            }
            flags = display = done = -1;
            presents.clear();
            completed.clear();
        }

        float rate() { flush(); return best; }

        // Low-activity launchers often have only one new frame (or none). An unchanged,
        // valid counter from a second snapshot is evidence of zero new UI frames.
        float delta(UiFrames previous) {
            if (previous == null || total < 0 || previous.total < 0 || total < previous.total
                    || pid != previous.pid || since != previous.since || (pid < 0 && since < 0))
                return Float.NaN;
            long dt = endNs - previous.endNs;
            if (dt < 150_000_000L || dt > 4_000_000_000L) return Float.NaN;
            double fps = (total - previous.total) * 1e9 / dt;
            return fps <= 500 ? (float) fps : Float.NaN;
        }
    }

    /** Use actual elapsed time reported by simpleperf, never infer instructions from clock rate. */
    static Map<Integer, Float> instructions(List<String> lines) {
        Map<Integer, Float> rates = new HashMap<>();
        double seconds = Double.NaN;
        for (String line : lines) {
            Matcher m = DURATION.matcher(line);
            if (m.find()) {
                try { seconds = Double.parseDouble(m.group(1)); }
                catch (NumberFormatException ignored) { }
            }
        }
        if (!(seconds > 0 && seconds < 5)) return rates;
        for (String line : lines) {
            Matcher m = INST.matcher(line);
            if (!m.matches()) continue;
            long id = number(m.group(1)), count = number(m.group(2).replace(",", ""));
            if (id >= 0 && id < 1024 && count >= 0)
                rates.put((int) id, (float) (count / seconds / 1e6));
        }
        return rates;
    }
}
