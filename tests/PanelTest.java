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

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--script")) { System.out.print(PanelRoot.SCRIPT); return; }
        testCpu();
        testStorageAndBattery();
        testFrames();
        testLayerSelection();
        testRoot();
        testProcesses();
        testTransientRoot();
        System.out.println("PASS: panel counters, frame timestamps, opt-in, denial, retry, cancellation and expiry");
    }
}
