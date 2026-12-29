package com.ppt.k90monitor;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** Local, on-demand process CPU sampler. Never execute user-controlled shell text. */
final class PanelProcesses {
    static final int LIMIT = 64;
    static final class Row {
        final int pid;
        final String name;
        final float cpu;
        Row(int pid, String name, float cpu) {
            this.pid = pid;
            this.name = name;
            this.cpu = cpu;
        }
    }
    static final class Snapshot {
        final List<Row> rows;
        final boolean root;
        final long at;
        Snapshot(List<Row> rows, boolean root, long at) {
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            this.root = root;
            this.at = at;
        }
    }

    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private final LongSupplier clock;
    private final Function<String, String> label;
    private Future<?> task;
    private Snapshot latest;
    private int generation;
    private boolean closed, active, root;

    PanelProcesses(LongSupplier clock, Function<String, String> label) {
        this.clock = clock;
        this.label = label;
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
            task = worker.submit(() -> sample(token, privileged));
        }
    }

    private void sample(int token, boolean privileged) {
        Snapshot result = null;
        try {
            List<Row> rows = read(privileged);
            boolean usedRoot = privileged;
            if (rows.isEmpty() && privileged) {
                rows = read(false);
                usedRoot = false;
            }
            List<Row> display = new ArrayList<>();
            for (Row row : rows) {
                String name = row.name;
                try {
                    String resolved = label.apply(name);
                    if (resolved != null && !resolved.trim().isEmpty()) name = resolved;
                } catch (RuntimeException ignored) { }
                display.add(new Row(row.pid, name, row.cpu));
            }
            result = new Snapshot(display, usedRoot, clock.getAsLong());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) { }
        synchronized (this) {
            if (closed || token != generation || !active) return;
            latest = result;
            task = worker.schedule(() -> sample(token, privileged), 1500, TimeUnit.MILLISECONDS);
        }
    }

    synchronized Snapshot current(long now) {
        return latest != null && now >= latest.at && now - latest.at <= 5500 ? latest : null;
    }

    synchronized void close() {
        configure(false, false);
        closed = true;
        worker.shutdownNow();
    }

    // Parse the LAST complete top table, use single-core percent (multi-core can exceed 100).
    // Only the first command token is retained; never display or persist command-line arguments.
    static List<Row> parse(List<String> lines) {
        List<Row> rows = new ArrayList<>();
        int pid = -1, cpu = -1, name = -1;
        for (String line : lines) {
            String[] cols = line.trim().split("\\s+");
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
                String process = cols[name];
                if (id <= 0 || !Float.isFinite(pct) || pct < 0 || pct > 100_000 || process.trim().isEmpty()) continue;
                if (process.length() > 180) process = process.substring(0, 180);
                rows.add(new Row(id, process, pct));
            } catch (NumberFormatException ignored) { }
        }
        rows.sort(Comparator.comparingDouble((Row value) -> value.cpu).reversed().thenComparingInt(v -> v.pid));
        return new ArrayList<>(rows.subList(0, Math.min(LIMIT, rows.size())));
    }

    private static List<Row> read(boolean privileged) throws Exception {
        // Toybox versions differ in supported -o columns. The default table is the fallback.
        List<Row> result = top(privileged, true);
        return result.isEmpty() ? top(privileged, false) : result;
    }

    private static List<Row> top(boolean privileged, boolean columns) throws Exception {
        String[] args = columns ? new String[]{"top", "-b", "-n", "2", "-d", "1", "-m", "64", "-o", "PID,%CPU,ARGS"}
                : new String[]{"top", "-b", "-n", "2", "-d", "1", "-m", "64"};
        Process p = (privileged ? new ProcessBuilder("su", "-c", String.join(" ", args))
                : new ProcessBuilder(args)).redirectErrorStream(true).start();
        FutureTask<List<String>> drain = new FutureTask<>(() -> {
            List<String> lines = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = in.readLine()) != null) if (lines.size() < 512 && line.length() <= 2048) lines.add(line);
            }
            return lines;
        });
        Thread thread = new Thread(drain, "panel-process-output");
        thread.setDaemon(true);
        thread.start();
        try {
            if (!p.waitFor(4500, TimeUnit.MILLISECONDS) || p.exitValue() != 0) return Collections.emptyList();
            return parse(drain.get(500, TimeUnit.MILLISECONDS));
        } finally {
            p.destroyForcibly();
            drain.cancel(true);
        }
    }
}
