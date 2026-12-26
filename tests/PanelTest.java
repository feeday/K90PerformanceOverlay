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
        near(PanelCounters.power(4.3f, -1000000), -4.3, "discharge");
        near(PanelCounters.power(4.2f, 500000), 2.1, "charge");
        check(Float.isNaN(PanelCounters.power(4.2f, Integer.MIN_VALUE)), "unavailable current");
        near(PanelCounters.swap(1000, 420), 58, "swap");
        check(Float.isNaN(PanelCounters.swap(0, 0)), "no swap");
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

    private static void testRoot() throws Exception {
        List<String> lines = Arrays.asList("K90_UID=0", "/sys/class/kgsl/kgsl-3d0/gpuclk|967000000",
                "C|cpu7 1 2 3 4", "SwapTotal: 4000 kB", "SwapFree: 3000 kB", "K90_END");
        check(PanelRoot.parse(lines.subList(1, lines.size()), 0, 0) == null, "missing uid");
        check(PanelRoot.parse(lines.subList(0, lines.size() - 1), 0, 0) == null, "partial output");
        PanelRoot.Sample valid = PanelRoot.parse(lines, 2000, 0);
        check(valid.cpu.containsKey(7) && valid.swapFree == 3000 && valid.nodes.size() == 1, "parse root output");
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

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--script")) { System.out.print(PanelRoot.SCRIPT); return; }
        testCpu();
        testStorageAndBattery();
        testFrames();
        testRoot();
        System.out.println("PASS: panel counters, frame timestamps, opt-in, denial, retry, cancellation and expiry");
    }
}
