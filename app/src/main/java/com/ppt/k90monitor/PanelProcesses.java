package com.ppt.k90monitor;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** On-demand local process snapshots. Sampling never changes the process being observed. */
final class PanelProcesses {
    // NAME is argv[0], not ARGS. One cat reads the counters for all accessible PIDs.
    static final String PROC_SCRIPT = """
            echo K90_PS
            ps -A -w -o PID,UID:10,NAME 2>/dev/null || ps -A -o PID,UID,NAME 2>/dev/null || ps -A 2>/dev/null
            echo K90_STAT
            cat /proc/[0-9]*/stat 2>/dev/null
            echo K90_DONE
            """;
    private static final String ROOT_HEADER = """
            PATH=/system/bin:/system/xbin
            export PATH
            [ "$(id -u)" = 0 ] || exit 1
            echo K90_ROOT
            """;
    private static final Pattern PACKAGE = Pattern.compile("[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+");
    private static final Pattern CPUINFO = Pattern.compile("^\\s*([0-9]+(?:[.,][0-9]+)?)%\\s+(\\d+)/([^\\s]+):\\s+.*$");
    private static final Pattern ANSI = Pattern.compile("\\x1b\\[[0-9;?]*[a-zA-Z]");
    private static final Comparator<Row> BY_LOAD = Comparator
            .comparingDouble((Row value) -> Float.isFinite(value.cpu) ? value.cpu : -1)
            .reversed().thenComparingInt(value -> value.pid);

    static final class Row {
        final int pid, uid, count;
        final long start;
        final String raw, name, pkg;
        final float cpu;

        Row(int pid, String name, float cpu) {
            this(pid, -1, -1, name, name, packageOf(name), cpu, 1);
        }

        Row(int pid, int uid, long start, String raw, String name, String pkg, float cpu, int count) {
            this.pid = pid;
            this.uid = uid;
            this.start = start;
            this.raw = raw;
            this.name = name;
            this.pkg = pkg;
            this.cpu = cpu;
            this.count = count;
        }

        boolean sameTarget(Row other) {
            return other != null && pid == other.pid && start == other.start && uid == other.uid
                    && raw.equals(other.raw) && pkg.equals(other.pkg);
        }

        boolean hasIdentity() {
            return pid > 1 && start > 0 && uid >= 10000 && !pkg.isEmpty()
                    && pkg.equals(packageOf(raw)) && raw.matches("[a-zA-Z0-9_.]+(:[a-zA-Z0-9_.-]+)?");
        }
    }

    static String packageOf(String name) {
        int sep = name.indexOf(':');
        String base = sep < 0 ? name : name.substring(0, sep);
        return PACKAGE.matcher(base).matches() ? base : "";
    }

    static final class Snapshot {
        final List<Row> rows, apps;
        final boolean root;
        final long at;
        final String source;
        Snapshot(List<Row> rows, boolean root, long at) {
            this(rows, root, at, root ? "ROOT" : "APP");
        }

        Snapshot(List<Row> rows, boolean root, long at, String source) {
            List<Row> sorted = new ArrayList<>(rows);
            sorted.sort(BY_LOAD);
            this.rows = Collections.unmodifiableList(sorted);
            this.apps = Collections.unmodifiableList(groupApps(sorted));
            this.root = root;
            this.at = at;
            this.source = source;
        }

        List<Row> list(boolean applications) { return applications ? apps : rows; }

        private static List<Row> groupApps(List<Row> rows) {
            Map<String, Row> groups = new HashMap<>();
            for (Row row : rows) {
                if (row.pkg.isEmpty()) continue;
                // Separate work profiles and cloned apps even if the package names match.
                String key = row.uid + "/" + row.pkg;
                Row old = groups.get(key);
                Row main = old == null || row.raw.equals(row.pkg) ? row : old;
                float total = row.cpu;
                if (old != null && Float.isFinite(old.cpu))
                    total = Float.isFinite(total) ? old.cpu + total : old.cpu;
                String title = main.name;
                if (!main.raw.equals(main.pkg)) {
                    int colon = title.lastIndexOf(':');
                    if (colon > 0) title = title.substring(0, colon);
                }
                groups.put(key, new Row(main.pid, main.uid, main.start, main.raw, title,
                        row.pkg, total, old == null ? 1 : old.count + 1));
            }
            List<Row> apps = new ArrayList<>(groups.values());
            apps.sort(BY_LOAD);
            return apps;
        }
    }

    static final class Counter {
        final int pid;
        final String comm;
        final long ticks, start;

        Counter(int pid, String comm, long ticks, long start) {
            this.pid = pid; this.comm = comm; this.ticks = ticks; this.start = start;
        }

        static Counter parse(String stat) {
            // comm may itself contain spaces and right parentheses. Field 3 follows the final ') '.
            int open = stat.indexOf(" ("), end = stat.lastIndexOf(") ");
            if (open < 1 || end <= open + 2) return null;
            String[] fields = stat.substring(end + 2).trim().split("\\s+", 21);
            if (fields.length < 20 || fields[0].equals("Z") || fields[0].equals("X")) return null;
            long pid = PanelCounters.number(stat.substring(0, open));
            long user = PanelCounters.number(fields[11]), kernel = PanelCounters.number(fields[12]);
            long start = PanelCounters.number(fields[19]);
            if (pid <= 0 || pid > Integer.MAX_VALUE || start < 0 || user < 0 || kernel < 0
                    || user > Long.MAX_VALUE - kernel) return null;
            return new Counter((int) pid, stat.substring(open + 2, end), user + kernel, start);
        }
    }

    static final class Reading {
        final Map<Integer, Counter> counters = new HashMap<>();
        final Map<Integer, String> names = new HashMap<>();
        final Map<Integer, Integer> owners = new HashMap<>();
        final long at;

        Reading(List<String> lines, long at) {
            this.at = at;
            int pid = -1, uid = -1, name = -1;
            boolean stats = false;
            for (String line : lines) {
                if (line.equals("K90_DONE")) break;
                if (line.equals("K90_STAT")) { stats = true; continue; }
                if (stats) {
                    Counter c = Counter.parse(line);
                    if (c != null) counters.put(c.pid, c);
                    continue;
                }
                String[] t = line.trim().split("\\s+");
                if (t.length < 2) continue;
                if (t[0].equals("PID") || t[0].equals("USER") || t[0].equals("UID")) {
                    for (int i = 0; i < t.length; i++) {
                        if (t[i].equals("PID")) pid = i;
                        if (t[i].equals("UID") || t[i].equals("USER")) uid = i;
                        if (t[i].equals("NAME") || t[i].equals("CMD") || t[i].equals("COMMAND")) name = i;
                    }
                    continue;
                }
                if (pid < 0 || name < 0 || t.length <= Math.max(name, Math.max(uid, pid))) continue;
                long id = PanelCounters.number(t[pid]);
                if (id < 1 || id > Integer.MAX_VALUE) continue;
                if (uid >= 0) {
                    long owner = PanelCounters.number(t[uid]);
                    if (owner >= 0 && owner <= Integer.MAX_VALUE) owners.put((int) id, (int) owner);
                }
                names.put((int) id, t[name]);
            }
        }

        List<Row> rows(Reading previous, long hz, Function<String, String> label) {
            List<Row> result = new ArrayList<>(counters.size());
            long dt = previous == null ? -1 : at - previous.at;
            for (Counter c : counters.values()) {
                String command = names.getOrDefault(c.pid, c.comm);
                int owner = owners.getOrDefault(c.pid, -1);
                float cpu = Float.NaN;
                Counter before = previous == null ? null : previous.counters.get(c.pid);
                if (before != null && c.start == before.start && c.ticks >= before.ticks
                        && hz > 0 && dt >= 100 && dt <= 6000) {
                    cpu = (float) ((c.ticks - before.ticks) * 100000.0 / (hz * dt));
                }
                result.add(display(c.pid, owner, c.start, command, cpu, label));
            }
            return result;
        }
    }

    private static Row display(int pid, int uid, long start, String raw, float cpu,
                               Function<String, String> label) {
        String pkg = packageOf(raw), name = raw;
        if (!pkg.isEmpty()) {
            String resolved = null;
            try { resolved = label.apply(pkg); } catch (RuntimeException ignored) { }
            if (resolved != null && !resolved.trim().isEmpty()) name = resolved + raw.substring(pkg.length());
            else if (uid >= 0 && uid % 100000 < 10000) pkg = ""; // no matching installed app for a daemon
        }
        return new Row(pid, uid, start, raw, name, pkg, cpu, 1);
    }

    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final LongSupplier clock;
    private final Function<String, String> label;
    private final long hz;
    private Future<?> task;
    private Snapshot latest;
    private int generation;
    private boolean closed, active, root;

    PanelProcesses(LongSupplier clock, Function<String, String> label, long hz) {
        this.clock = clock;
        this.label = label;
        this.hz = hz;
    }

    synchronized void configure(boolean enabled, boolean privileged) {
        if (closed || (enabled == active && (!enabled || root == privileged))) return;
        generation++;
        if (task != null) task.cancel(true);
        task = null;
        latest = null;
        active = enabled;
        root = privileged;
        if (enabled) {
            int token = generation;
            task = worker.submit(() -> sample(token, privileged, null));
        }
    }

    private void sample(int token, boolean privileged, Reading previous) {
        Snapshot result;
        Reading next = null;
        try {
            List<String> data = execute(privileged, PROC_SCRIPT);
            Reading reading = new Reading(data, clock.getAsLong());
            List<Row> rows = reading.rows(previous, hz, label);
            String source = privileged ? "ROOT" : "APP";
            if (!rows.isEmpty()) {
                next = reading;
            } else {
                // Preserve the verified permission level across all fallback readers.
                List<Row> fallback = parse(execute(privileged, "top -b -n 2 -d 1 -o PID,%CPU,NAME 2>/dev/null || top -b -n 2 -d 1"));
                if (fallback.isEmpty() && privileged) fallback = cpuInfo(execute(true, "dumpsys -t 2 cpuinfo"));
                for (Row item : fallback)
                    rows.add(display(item.pid, reading.owners.getOrDefault(item.pid, -1), -1, item.raw, item.cpu, label));
                if (rows.isEmpty()) {
                    for (Map.Entry<Integer, String> entry : reading.names.entrySet())
                        rows.add(display(entry.getKey(), reading.owners.getOrDefault(entry.getKey(), -1),
                                -1, entry.getValue(), Float.NaN, label));
                }
                if (privileged) source = "兼容";
            }
            if (rows.isEmpty()) source = privileged ? "Root 进程数据受限" : "普通权限下进程受限";
            result = new Snapshot(rows, privileged, clock.getAsLong(), source);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        } catch (Exception ignored) {
            result = new Snapshot(Collections.emptyList(), privileged, clock.getAsLong(),
                    privileged ? "Root 进程读取失败，重试中" : "进程读取失败，重试中");
        }
        synchronized (this) {
            if (closed || token != generation || !active) return;
            latest = result;
            Reading baseline = next;
            task = worker.schedule(() -> sample(token, privileged, baseline), 1100, TimeUnit.MILLISECONDS);
        }
    }

    synchronized Snapshot current(long now) {
        return latest != null && now >= latest.at && now - latest.at <= 6000 ? latest : null;
    }

    synchronized void close() {
        configure(false, false);
        closed = true;
        worker.shutdownNow();
    }

    static List<Row> parse(List<String> lines) {
        List<Row> rows = new ArrayList<>();
        int pid = -1, cpu = -1, name = -1;
        for (String line : lines) {
            String[] cols = ANSI.matcher(line).replaceAll("").trim().split("\\s+");
            int nextPid = -1, nextCpu = -1, nextName = -1;
            for (int i = 0; i < cols.length; i++) {
                String key = cols[i].toUpperCase(Locale.ROOT).replace("[", "").replace("]", "");
                if (key.equals("PID")) nextPid = i;
                if (key.equals("%CPU") || key.equals("CPU%") || key.equals("PCPU")) nextCpu = i;
                if (key.equals("NAME") || key.equals("COMMAND") || key.equals("CMD") || key.equals("ARGS") || key.equals("COMM"))
                    nextName = i;
            }
            if (nextPid >= 0 && nextCpu >= 0 && nextName >= 0) {
                pid = nextPid; cpu = nextCpu; name = nextName;
                rows.clear();
                continue;
            }
            if (pid < 0 || cols.length <= Math.max(pid, Math.max(cpu, name))) continue;
            try {
                int id = Integer.parseInt(cols[pid]);
                float pct = Float.parseFloat(cols[cpu].replace("%", "").replace(',', '.'));
                String nameValue = cols[name];
                if (id <= 0 || !Float.isFinite(pct) || pct < 0 || pct > 100_000 || nameValue.isEmpty()) continue;
                rows.add(new Row(id, nameValue, pct));
            } catch (NumberFormatException ignored) { }
        }
        rows.sort(BY_LOAD);
        return rows;
    }

    static List<Row> cpuInfo(List<String> lines) {
        List<Row> rows = new ArrayList<>();
        for (String line : lines) {
            Matcher m = CPUINFO.matcher(line);
            if (!m.matches()) continue;
            try {
                int pid = Integer.parseInt(m.group(2));
                float pct = Float.parseFloat(m.group(1).replace(',', '.'));
                if (pid > 0 && Float.isFinite(pct) && pct >= 0)
                    rows.add(new Row(pid, m.group(3), pct));
            } catch (NumberFormatException ignored) { }
        }
        return rows;
    }

    private static List<String> execute(boolean privileged, String command) throws Exception {
        Process p = new ProcessBuilder(privileged ? "su" : "/system/bin/sh", "-c",
                (privileged ? ROOT_HEADER : "") + command).redirectErrorStream(true).start();
        FutureTask<List<String>> drain = new FutureTask<>(() -> {
            List<String> lines = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = in.readLine()) != null)
                    if (lines.size() < 32768 && line.length() <= 2048) lines.add(line);
            }
            return lines;
        });
        Thread thread = new Thread(drain, "panel-process-output");
        thread.setDaemon(true);
        thread.start();
        try {
            if (!p.waitFor(4500, TimeUnit.MILLISECONDS)) return Collections.emptyList();
            List<String> lines = drain.get(800, TimeUnit.MILLISECONDS);
            if (privileged && !lines.contains("K90_ROOT")) throw new java.io.IOException("Root unavailable");
            return lines;
        } finally {
            p.destroyForcibly();
            drain.cancel(true);
        }
    }
}
