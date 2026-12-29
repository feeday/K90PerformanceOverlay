package com.ppt.k90monitor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Standalone host tests. Uses synthetic data and injected requests; never launches su. */
public final class PanelTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    private static void near(double value, double target, String what) {
        check(Math.abs(value - target) < 0.01, what + " = " + value);
    }

    private static void eventually(BooleanSupplier condition, String what) throws Exception {
        for (int i = 0; i < 200; i++) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(5);
        }
        throw new AssertionError(what);
    }

    private static Map<Integer, PanelCounters.Tick> cpu(String... lines) {
        Map<Integer, PanelCounters.Tick> result = new HashMap<>();
        for (String line : lines) PanelCounters.addCpu(result, line);
        return result;
    }

    private static void testCpu() {
        PanelCounters.Cpu counter = new PanelCounters.Cpu();
        check(counter.sample(cpu("cpu 60 0 0 40 0 0 0 0 22 3", "cpu6 80 0 0 20"), 100).isEmpty(), "warmup");
        Map<Integer, Float> values = counter.sample(cpu("cpu 90 0 0 100 10 0 0 0 50 5",
                "cpu6 80 0 0 120", "cpu7 1 0 0 3"), 1100);
        near(values.get(-1), 30, "iowait is idle and guest not counted twice");
        near(values.get(6), 0, "idle is measured, not missing");
        check(!values.containsKey(7), "new core has no baseline");
        check(counter.sample(cpu(), 1100) == values, "repeat of slow snapshot");
        check(counter.sample(cpu("cpu6 10 0 0 10"), 2100).isEmpty(), "reset");
        check(counter.sample(cpu("cpu6 25 0 0 15"), 9100).isEmpty(), "suspend");
        check(cpu("cpu0 broken 0 0 0", "cpu1 1 1", "cpu2 -1 0 0 1").isEmpty(), "malformed");
        near(PanelCounters.gpuPair("125 500"), 25, "KGSL busy interval");
        check(Float.isNaN(PanelCounters.gpuPair("2 0")) && Float.isNaN(PanelCounters.gpuPair("200 100")),
                "invalid KGSL pair");
    }

    private static void testStorageAndBattery() {
        PanelCounters.Disk disk = new PanelCounters.Disk();
        disk.sample("sda", "0 0 20 1 2 3 100 4", 100);
        check(Double.isNaN(disk.readBps), "first disk sample");
        disk.sample("sda", "0 0 4116 1 2 3 2148 4", 2100);
        near(disk.readBps, 1048576, "read sectors");
        near(disk.writeBps, 524288, "write sectors");
        disk.sample("sda", "0 0 4116 1 2 3 2148 4", 2100);
        near(disk.writeBps, 524288, "cached root speeds");
        disk.sample("mmcblk0", "0 0 8000 1 2 3 8000", 3100);
        check(Double.isNaN(disk.readBps), "do not mix devices");
        disk.sample("mmcblk0", "0 0 0 1 2 3 0", 4100);
        check(Double.isNaN(disk.readBps), "device reset");
        for (int current : new int[]{1250000, -1250000}) {
            near(PanelCounters.power(4, current, PanelCounters.Flow.DISCHARGING), -5, "discharge");
            near(PanelCounters.power(4, current, PanelCounters.Flow.CHARGING), 5, "charge");
            check(Float.isNaN(PanelCounters.power(4, current, PanelCounters.Flow.UNKNOWN)), "ambiguous direction");
        }
        near(PanelCounters.power(4, 0, PanelCounters.Flow.UNKNOWN), 0, "idle");
        check(Float.isNaN(PanelCounters.power(4.2f, Integer.MIN_VALUE, PanelCounters.Flow.CHARGING)), "missing current");
        check(Float.isNaN(PanelCounters.power(Float.NaN, 10, PanelCounters.Flow.DISCHARGING)), "missing voltage");
    }

    private static void testFrames() {
        List<String> lines = new ArrayList<>(Arrays.asList("8333333", "0 0 0", "12 9223372036854775807 12"));
        check(Float.isNaN(PanelCounters.frameRate(lines, 1_000_000_000L)), "no refresh rate masquerading as FPS");
        for (int i = 0; i <= 60; ++i) lines.add("1 " + (1_000_000_000L + i * 1_000_000_000L / 60) + " 2");
        lines.add(lines.get(8));
        near(PanelCounters.frameRate(lines, 2_010_000_000L), 60, "actual presents only");
        check(Float.isNaN(PanelCounters.frameRate(lines, 2_900_000_000L)), "frozen frame history");
        check(Float.isNaN(PanelCounters.frameRate(lines, 500_000_000L)), "future frames");
        check(PanelCounters.instructions(Arrays.asList("0  312,000,000 instructions")).isEmpty(), "unknown interval");
        near(PanelCounters.instructions(Arrays.asList(" 7  312,000,000  instructions #", "Total test time: 0.25 seconds."))
                .get(7), 1248, "M instructions/sec");
    }

    private static void testLayerSelection() throws Exception {
        // Run only the frame query with a local fake dumpsys. No su, device or real names.
        String stub = """
                dumpsys() {
                  case "$3 $4" in
                    "window displays") echo 'mCurrentFocus=null';;
                    "activity activities") echo 'topResumedActivity=ActivityRecord{aa u10 game.test/.Play t3}';;
                    "SurfaceFlinger --list")
                      echo 'RequestedLayerState{SurfaceView[game.test/.Play](BLAST)#42 parentId=8 z=1}'
                      echo 'SurfaceView[game.test/.Stale](BLAST)#51'
                      echo 'SurfaceView[another.game.test/.Play](BLAST)#54'
                      echo 'Background for SurfaceView[game.test/.Play](BLAST)#55'
                      echo 'game.test/.Play#60';;
                    "SurfaceFlinger --latency")
                      echo 8333333
                      case "$5" in
                        'SurfaceView[game.test/.Stale](BLAST)#51') echo '0 0 0';;
                        'SurfaceView[game.test/.Play](BLAST)#42')
                          echo '10 1900000000 3'; echo '20 1950000000 4'; echo '30 2000000000 5';;
                        'game.test/.Play#60')
                          echo '10 1910000000 3'; echo '20 1940000000 4'; echo '30 1990000000 5';;
                        *) echo '1 1 1';;
                      esac;;
                  esac
                }
                """;
        Process fake = new ProcessBuilder("sh", "-c", stub + PanelRoot.FRAME_SCRIPT).start();
        List<String> output = new java.io.BufferedReader(new java.io.InputStreamReader(fake.getInputStream()))
                .lines().toList();
        check(fake.waitFor() == 0 && !output.contains("F|1 1 1") && java.util.Collections.frequency(output, "L|") == 3,
                "layer filtering " + output);
        near(new PanelRoot.Sample(output, 0, 2_020_000_000L).fps, 20, "wrapped layer, stale sibling, no mixed frames");
        check(Float.isNaN(new PanelRoot.Sample(output, 0, 4_000_000_000L).fps), "frozen output");
        near(new PanelRoot.Sample(Arrays.asList("P|", "F|1 1900000000 2", "F|1 1950000000 2",
                "F|1 2000000000 2", "L|2010000000", "L|"), 0, 2_900_000_000L).fps, 20, "slow fallback");
        check("无图层".equals(new PanelRoot.Sample(Arrays.asList("P|"), 0, 0).fpsHint), "no match");
        check("无新帧".equals(new PanelRoot.Sample(Arrays.asList("P|", "L|"), 0, 0).fpsHint), "no frames");
    }

    private static void testRoot() throws Exception {
        List<String> lines = Arrays.asList("K90_UID=0", "/sys/class/kgsl/kgsl-3d0/gpuclk|967000000",
                "C|cpu7 1 2 3 4", "K90_END");
        check(PanelRoot.parse(lines.subList(1, lines.size()), 0, 0) == null, "missing uid");
        check(PanelRoot.parse(lines.subList(0, lines.size() - 1), 0, 0) == null, "partial output");
        PanelRoot.Sample valid = PanelRoot.parse(lines, 2000, 0);
        check(valid.cpu.containsKey(7) && valid.nodes.size() == 1, "parse root output");
        AtomicInteger calls = new AtomicInteger();
        PanelRoot session = new PanelRoot(initial -> calls.incrementAndGet() == 1 ? null : valid);
        try {
            session.configure(false, true);
            session.configure(true, false);
            check(calls.get() == 0 && "APP".equals(session.status(2000)), "no implicit su");
            session.configure(true, true);
            eventually(() -> session.status(2000).contains("回退"), "rejection fallback");
            session.configure(false, true);
            session.configure(true, true);
            check(calls.get() == 1 && session.status(2000).contains("回退"), "no denial loop");
            session.configure(true, false);
            session.configure(true, true);
            eventually(() -> session.current(2000) != null, "manual retry");
            check(calls.get() == 2 && "ROOT".equals(session.status(2000)), "successful root");
            check(session.current(5501) == null, "drop stale data");
            session.configure(false, true);
            check(session.current(2100) == null && "APP".equals(session.status(2100)), "mode change");
        } finally { session.close(); }

        CountDownLatch entered = new CountDownLatch(1), stopped = new CountDownLatch(1);
        PanelRoot slow = new PanelRoot(initial -> {
            entered.countDown();
            try { Thread.sleep(60000); }
            catch (InterruptedException ignored) { stopped.countDown(); }
            return valid;
        });
        try {
            slow.configure(true, true);
            check(entered.await(1, TimeUnit.SECONDS), "pending root");
            slow.configure(true, false);
            check(stopped.await(1, TimeUnit.SECONDS), "cancel in-flight request");
            check(slow.current(2100) == null, "late success ignored after revocation");
        } finally { slow.close(); }
    }

    private static void testProcesses() {
        List<PanelProcesses.Row> rows = PanelProcesses.parse(Arrays.asList(
                "PID %CPU ARGS", "1 99.0 first.sample", "PID [%CPU] ARGS",
                "42 174.7 game.test extra private-arg", "11 8.3 sys.ui",
                "12 NaN invalid", "13 -1 bad", "22 3.0 k90.monitor"));
        check(rows.size() == 3 && rows.get(0).pid == 42
                && rows.get(0).name.equals("game.test"), "process parse, second table, hide arguments");
        near(rows.get(0).cpu, 174.7f, "multi-core CPU not capped at 100");
        check(rows.get(1).pid == 11 && rows.get(2).pid == 22, "process ranking");
        check(PanelProcesses.parse(Arrays.asList("PID USER PR NI VIRT RES SHR S %CPU %MEM TIME+ NAME",
                "17 root 20 0 0 0 0 R 25.6 0.0 0:00.01 worker")).size() == 1,
                "default top format");
    }

    private static void testTransientRoot() throws Exception {
        PanelRoot.Sample valid = PanelRoot.parse(Arrays.asList("K90_UID=0",
                "P|game.test", "K90_END"), 2000, 0);
        check(valid.foreground.equals("game.test"), "foreground identity");
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch recovered = new CountDownLatch(1);
        PanelRoot session = new PanelRoot(initial -> {
            int n = calls.incrementAndGet();
            if (n == 2) return null;
            if (n == 3) recovered.countDown();
            return valid;
        });
        try {
            session.configure(true, true);
            check(recovered.await(5, TimeUnit.SECONDS), "authorized root retries a transient failure");
            check(session.authorized() && session.current(2000) != null, "root remains authorized");
        } finally { session.close(); }
    }

    private static void testDesktop() throws Exception {
        String stub = """
                dumpsys() {
                  case "$3 $4" in
                    "window displays") echo 'mCurrentFocus=Window{e8 u0 com.miui.home/.launcher.Launcher}';;
                    "SurfaceFlinger --list")
                       echo 'RequestedLayerState{com.miui.home.fake/.Launcher#11 parentId=8}'
                       echo 'RequestedLayerState{Wallpaper com.miui.home#7 parentId=8}';;
                    "SurfaceFlinger --latency") echo '1 1 1';;
                    "gfxinfo com.miui.home")
                       echo '** Graphics info for pid 414 [com.miui.home] **'
                       echo 'Stats since: 120000000ns'
                       echo 'Total frames rendered: 400'
                       echo '---PROFILEDATA---'
                       echo 'Flags,IntendedVsync,FrameCompleted,DisplayPresentTime,'
                       echo '0,1,1800000000,1900000000,'
                       echo '1,2,1880000000,1920000000,'
                       echo '0,3,1890000000,1950000000,'
                       echo '0,4,1940000000,2000000000,'
                       echo '---PROFILEDATA---';;
                  esac
                }
                """;
        Process fake = new ProcessBuilder("sh", "-c", stub + PanelRoot.FRAME_SCRIPT).start();
        List<String> output = new java.io.BufferedReader(new java.io.InputStreamReader(fake.getInputStream()))
                .lines().toList();
        check(fake.waitFor() == 0 && !output.contains("L|") && output.contains("P|com.miui.home"),
                "desktop package filtering " + output);
        PanelRoot.Sample launcher = new PanelRoot.Sample(output, 2030, 2_030_000_000L);
        near(launcher.uiRate, 20, "no matching SF layer, use actual UI timestamps");
        PanelRoot.Sample idle = new PanelRoot.Sample(output, 3030, 3_030_000_000L);
        check(Float.isNaN(idle.uiRate), "old frames are not a new animation");
        near(idle.ui.delta(launcher.ui), 0, "stationary counter means zero UI frames");
        List<String> few = new ArrayList<>(output);
        few.set(few.indexOf("G|Total frames rendered: 400"), "G|Total frames rendered: 418");
        PanelRoot.Sample moving = new PanelRoot.Sample(few, 4030, 4_030_000_000L);
        near(moving.ui.delta(idle.ui), 18, "launcher slow desktop counter");
        check(Float.isNaN(idle.ui.delta(moving.ui)), "counter reset rejected");
        few.set(few.indexOf("G|Stats since: 120000000ns"), "G|Stats since: 2120000000ns");
        check(Float.isNaN(new PanelRoot.Sample(few, 4030, 4_030_000_000L).ui.delta(idle.ui)),
                "changed stats session rejected");
        List<String> fallback = Arrays.asList("P|com.miui.home", "G|Flags,FrameCompleted,DisplayPresentTime,",
                "G|0,1900000000,0,", "G|0,1950000000,0,", "G|0,2000000000,9223372036854775807,");
        near(new PanelRoot.Sample(fallback, 2030, 2_030_000_000L).uiRate, 20, "completed frame fallback");
        String layers = stub.replace("Wallpaper com.miui.home#7", "Launcher (BLAST)#7");
        Process alias = new ProcessBuilder("sh", "-c", layers + PanelRoot.FRAME_SCRIPT).start();
        List<String> aliases = new java.io.BufferedReader(new java.io.InputStreamReader(alias.getInputStream()))
                .lines().toList();
        check(alias.waitFor() == 0 && java.util.Collections.frequency(aliases, "L|") == 1, "MIUI home alias");
    }

    private static String stat(int pid, String name, long ticks, long start) {
        return pid + " (" + name + ") S 1 1 1 0 0 0 0 0 0 0 " + ticks
                + " 2 0 0 20 0 1 0 " + start + " 4096 42";
    }

    private static void testProcCounters() throws Exception {
        List<String> data = new ArrayList<>(List.of("K90_PS", "PID UID NAME", "123 10555 example.app",
                "128 10555 example.app:worker", "130 1000 system_server", "131 1010555 example.app", "K90_STAT",
                stat(123, "example.app", 400, 7), stat(128, "worker (xyz)", 200, 8),
                stat(130, "system_server", 900, 9), stat(131, "example.app", 300, 10), "K90_DONE"));
        PanelProcesses.Reading before = new PanelProcesses.Reading(data, 1000);
        check(before.counters.size() == 4 && before.counters.get(128).start == 8, "comm with parentheses");
        check(before.rows(null, 100, n -> null).stream().allMatch(r -> !Float.isFinite(r.cpu)),
                "display names immediately without a made up usage value");
        data.set(7, stat(123, "example.app", 530, 7));
        data.set(8, stat(128, "worker (xyz)", 245, 8));
        data.set(9, stat(130, "system_server", 999, 777));
        PanelProcesses.Reading after = new PanelProcesses.Reading(data, 2000);
        PanelProcesses.Snapshot snap = new PanelProcesses.Snapshot(after.rows(before, 100, n -> "游戏"), true, 2000);
        check(snap.rows.size() == 4 && snap.apps.size() == 2, "group by package and user, keep system processes");
        near(snap.apps.get(0).cpu, 175, "sum app and worker CPU");
        check(snap.apps.get(0).name.equals("游戏") && snap.apps.get(0).pid == 123
                && snap.apps.get(0).count == 2 && snap.apps.get(0).hasIdentity(), "stable app target");
        check(!Float.isFinite(snap.rows.get(3).cpu), "reused PID cannot inherit CPU");
        check(!snap.rows.get(0).sameTarget(snap.rows.get(1)), "guard against resorting");
        List<PanelProcesses.Row> many = new ArrayList<>();
        for (int i = 1; i <= 500; i++) many.add(new PanelProcesses.Row(i, "pkg.test" + i, i * .1f));
        check(new PanelProcesses.Snapshot(many, true, 2000).rows.size() == 500, "no old 64-row cap");
        List<PanelProcesses.Row> backup = PanelProcesses.cpuInfo(List.of(
                "  120.5% 33/example.app:worker: 100% user + 20% kernel", "  20% TOTAL: 7% user"));
        check(backup.size() == 1 && backup.get(0).name.equals("example.app:worker"), "cpuinfo format");
        check(PanelProcesses.parse(List.of("\033[7mPID [%CPU] NAME\033[0m", "15 28.5 sample")).size() == 1,
                "colored toybox columns");
        Process syntax = new ProcessBuilder("sh", "-n", "-c", PanelProcesses.PROC_SCRIPT).start();
        check(syntax.waitFor() == 0, "snapshot syntax");
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--script")) { System.out.print(PanelRoot.SCRIPT); return; }
        testCpu();
        testStorageAndBattery();
        testFrames();
        testLayerSelection();
        testRoot();
        testProcesses();
        testProcCounters();
        testDesktop();
        testTransientRoot();
        System.out.println("PASS: process snapshots, grouping, foreground FPS, desktop UI fallback, Root opt-in, retry and expiry");
    }
}
