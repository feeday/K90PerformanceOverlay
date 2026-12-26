package com.ppt.k90monitor;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Optional single-flight, read-only sampler. Never run su from a UI or normal sampling thread. */
final class PanelRoot {
    static final String KGSL = "/sys/class/kgsl/kgsl-3d0";
    static final String GMEM = "/sys/class/kgsl/kgsl/page_alloc";
    static final String DMC = "/sys/class/devfreq/dmc/cur_freq";
    static final String MCCC = "/sys/kernel/debug/clk/measure_only_mccc_clk/clk_measure";
    static final String[] EXTRA = {
        KGSL + "/gpu_busy_percentage", KGSL + "/devfreq/gpu_load", KGSL + "/gpu_load",
        KGSL + "/gpubusy", KGSL + "/devfreq/gpubusy", KGSL + "/devfreq/cur_freq",
        KGSL + "/gpuclk", KGSL + "/clock_mhz", GMEM, DMC, MCCC,
        "/sys/block/sda/stat", "/sys/block/mmcblk0/stat", "/sys/class/scsi_host/host0/proc_name",
        "/sys/class/power_supply/battery/current_now", "/sys/class/power_supply/battery/voltage_now"
    };

    // Only constant paths and commands. The layer name stays a single quoted dumpsys argument.
    // Only timestamps, counters and hardware nodes leave the subprocess, never app names.
    static final String SCRIPT = """
            PATH=/system/bin:/system/xbin
            export PATH
            [ "$(id -u)" = 0 ] || exit 1
            printf 'K90_UID=0\\n'
            node() {
              [ -r "$1" ] || return
              v=
              IFS= read -r v < "$1" 2>/dev/null
              [ -n "$v" ] && printf '%s|%s\\n' "$1" "$v"
            }
            for f in @NODES@; do node "$f"; done
            base=/sys/devices/system/cpu
            node "$base/present"
            node "$base/online"
            for d in "$base"/cpu[0-9]*; do
              node "$d/online"
              node "$d/cpufreq/cpuinfo_cur_freq"
              node "$d/cpufreq/scaling_cur_freq"
            done
            for d in "$base"/cpufreq/policy[0-9]*; do
              for n in related_cpus affected_cpus scaling_cur_freq cpuinfo_cur_freq; do node "$d/$n"; done
            done
            for d in /sys/class/thermal/thermal_zone[0-9]*; do
              t=
              IFS= read -r t < "$d/type" 2>/dev/null
              case "$t" in
                *cpu*|*CPU*|*gpu*|*GPU*|*ddr*|*DDR*|*dram*|*DRAM*)
                  printf '%s/type|%s\\n' "$d" "$t"
                  node "$d/temp";;
              esac
            done
            while IFS= read -r line; do
              case "$line" in cpu*) printf 'C|%s\\n' "$line";; *) break;; esac
            done < /proc/stat
            grep -E '^Swap(Total|Free):' /proc/meminfo
            pkg=$(dumpsys -t 1 window displays 2>/dev/null |
              sed -nE 's/.*mCurrentFocus=Window\\{[^ ]+ u[0-9]+ ([a-zA-Z0-9._]+)\\/.*/\\1/p' | head -n 1)
            if [ -n "$pkg" ]; then
              layer=$(dumpsys -t 1 SurfaceFlinger --list 2>/dev/null | (
                best=
                while IFS= read -r name; do
                  case "$name" in
                    *Background*|*Splash*|*Snapshot*|*Dim\\ Layer*|*WindowToken*|*ActivityRecord*) continue;;
                    *SurfaceView*"$pkg/"*BLAST*) best="$name"; break;;
                    *SurfaceView*"$pkg/"*) best="$name";;
                    *" $pkg/"*BLAST*|"$pkg/"*BLAST*|"$pkg/"*\\#*) [ -n "$best" ] || best="$name";;
                  esac
                done
                printf '%s' "$best"
              ))
              if [ -n "$layer" ]; then
                dumpsys -t 1 SurfaceFlinger --latency "$layer" 2>/dev/null |
                  sed -nE '/^[[:space:]]*[0-9]+[[:space:]]+[0-9]+[[:space:]]+[0-9]+[[:space:]]*$/s/^/F|/p'
              fi
            fi
            # Some simpleperf builds relax kernel policy on startup. Never request that change.
            if [ -x /system/bin/simpleperf ] && [ "$(cat /proc/sys/kernel/perf_event_paranoid)" = -1 ]; then
              /system/bin/simpleperf stat -a --per-core -e instructions --duration 0.25 2>&1 |
                sed -nE '/instructions|Total test time/s/^/I|/p'
            fi
            printf 'K90_END\\n'
            """.replace("@NODES@", String.join(" ", EXTRA));

    static final class Sample {
        final long at;
        final Map<String, String> nodes = new HashMap<>();
        final Map<Integer, PanelCounters.Tick> cpu = new HashMap<>();
        final Map<Integer, Float> inst;
        final float fps;
        long swapTotal = -1, swapFree = -1;
        Sample(List<String> lines, long at, long nowNs) {
            this.at = at;
            List<String> frames = new ArrayList<>(), perf = new ArrayList<>();
            for (String line : lines) {
                if (line.startsWith("C|")) PanelCounters.addCpu(cpu, line.substring(2));
                else if (line.startsWith("F|")) frames.add(line.substring(2));
                else if (line.startsWith("I|")) perf.add(line.substring(2));
                else if (line.startsWith("SwapTotal:")) swapTotal = kib(line);
                else if (line.startsWith("SwapFree:")) swapFree = kib(line);
                else if (line.startsWith("/sys/")) {
                    int sep = line.indexOf('|');
                    if (sep > 0) nodes.put(line.substring(0, sep), line.substring(sep + 1).trim());
                }
            }
            fps = PanelCounters.frameRate(frames, nowNs);
            inst = PanelCounters.instructions(perf);
        }

        static long kib(String line) {
            String[] v = line.trim().split("\\s+");
            return v.length == 3 && v[2].equals("kB") ? PanelCounters.number(v[1]) : -1;
        }

        boolean fresh(long now) { return now >= at && now - at <= 3500; }
    }

    interface Request { Sample read(boolean initial) throws Exception; }
    private final Request request;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    private Future<?> task;
    private int generation;
    private boolean denied, closed;
    private Sample latest;

    PanelRoot(LongSupplier elapsedMs) { this(first -> readBatch(first, elapsedMs)); }
    PanelRoot(Request request) { this.request = request; }

    synchronized void configure(boolean panel, boolean consent) {
        if (closed) return;
        if (!consent) denied = false;
        if (!panel || !consent) {
            generation++;
            if (task != null) task.cancel(true);
            task = null;
            latest = null;
        } else if (task == null && !denied) {
            int token = ++generation;
            task = worker.submit(() -> run(token, true));
        }
    }

    private void run(int token, boolean initial) {
        Sample result = null;
        try { result = request.read(initial); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        catch (Exception ignored) { }
        synchronized (this) {
            if (token != generation || closed) return;
            latest = result;
            if (result == null) {
                denied = true;
                task = null;
                return;
            }
            task = worker.schedule(() -> run(token, false), 1500, TimeUnit.MILLISECONDS);
        }
    }

    synchronized Sample current(long now) {
        return latest != null && latest.fresh(now) ? latest : null;
    }

    synchronized String status(long now) {
        if (denied) return "APP · 回退";
        if (task == null) return "APP";
        if (current(now) != null) return "ROOT";
        return latest == null ? "授权中" : "APP · 等待";
    }

    synchronized void close() {
        configure(false, false);
        closed = true;
        worker.shutdownNow();
    }

    static Sample parse(List<String> lines, long at, long nowNs) {
        if (lines.isEmpty() || !"K90_UID=0".equals(lines.get(0))
                || !"K90_END".equals(lines.get(lines.size() - 1))) return null;
        return new Sample(lines, at, nowNs);
    }

    private static Sample readBatch(boolean initial, LongSupplier elapsedMs) throws Exception {
        Process process = new ProcessBuilder("su", "-c", SCRIPT)
                .redirectErrorStream(true).start();
        FutureTask<List<String>> drain = new FutureTask<>(() -> {
            List<String> lines = new ArrayList<>();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = in.readLine()) != null) {
                    if (lines.size() < 2048 && line.length() < 512) lines.add(line);
                }
            }
            return lines;
        });
        try {
            Thread t = new Thread(drain, "panel-root-output");
            t.setDaemon(true);
            t.start();
            if (!process.waitFor(initial ? 15000 : 4500, TimeUnit.MILLISECONDS)
                    || process.exitValue() != 0) return null;
            return parse(drain.get(500, TimeUnit.MILLISECONDS),
                    elapsedMs.getAsLong(), System.nanoTime());
        } finally {
            process.destroyForcibly();
            drain.cancel(true);
        }
    }
}
