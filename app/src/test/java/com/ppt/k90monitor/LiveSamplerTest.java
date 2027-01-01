package com.ppt.k90monitor;

import org.junit.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LiveSamplerTest {
    private static void await(Semaphore ready) throws InterruptedException {
        assertTrue("worker did not finish", ready.tryAcquire(3, TimeUnit.SECONDS));
    }

    // Model an uninterruptible sysfs read. No timeouts depend on real device speed.
    private static void stall(CountDownLatch release) {
        while (true) {
            try {
                release.await();
                return;
            } catch (InterruptedException ignored) { }
        }
    }

    @Test public void stalledTemperatureDoesNotStopNetworkOrOverwriteItsOwnReplacement() throws Exception {
        Semaphore ready = new Semaphore(0), started = new Semaphore(0), returned = new Semaphore(0);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger readerIds = new AtomicInteger();
        try (LiveSampler<Integer, Integer> temp = new LiveSampler<>("temp", readerIds::incrementAndGet, ready::release);
             LiveSampler<NetworkDisplayReader, NetworkDisplayReader.State> net =
                     new LiveSampler<>("net", () -> new NetworkDisplayReader(null), ready::release)) {
            temp.request(0, id -> 401);
            await(ready);
            assertEquals(401, temp.latest(0).intValue());
            temp.request(1000, id -> {
                started.release();
                stall(release);
                returned.release();
                return 880;
            });
            await(started);
            for (int i = 1; i <= 3; i++) {
                int now = i * 1000;
                net.request(now, r -> r.rates(now, now * 2L, now));
                await(ready);
                if (i > 1) assertEquals(2000, net.latest(now).downBytesPerSec, 0);
                if (i < 3) assertEquals(401, temp.latest(now).intValue());
                else assertNull(temp.latest(now));
            }
            temp.request(4000, id -> 400 + id);
            await(ready);
            assertEquals(402, temp.latest(4000).intValue());
            release.countDown();
            await(returned);
            assertEquals(402, temp.latest(4050).intValue());
        } finally {
            release.countDown();
        }
    }

    @Test public void compactReadoutStillShowsTemperatureWhenTrafficCountersHang() throws Exception {
        Semaphore ready = new Semaphore(0), started = new Semaphore(0);
        CountDownLatch release = new CountDownLatch(1);
        try (LiveSampler<Object, NetworkDisplayReader.State> net =
                     new LiveSampler<>("net", Object::new, ready::release);
             LiveSampler<Object, MetricReader.Snapshot> thermal =
                     new LiveSampler<>("thermal", Object::new, ready::release)) {
            net.request(0, r -> {
                started.release();
                stall(release);
                return new NetworkDisplayReader.State();
            });
            await(started);
            MetricReader.Snapshot device = new MetricReader.Snapshot();
            device.cpuFreqMHz = 1320;
            for (int i = 0; i < 3; i++) {
                int now = i * 1000;
                thermal.request(now, reader -> {
                    MetricReader.Snapshot scan = new MetricReader.Snapshot();
                    scan.cpuTempC = 40 + now / 1000;
                    return scan;
                });
                await(ready);
                device.applyTemperatures(thermal.latest(now));
                assertNull(net.latest(now));
                CutoutLayout.Readout row = OverlayMonitorService.readout(device,
                        new NetworkDisplayReader.State(), Float.NaN,
                        DisplayItem.defaults(OverlayMonitorService.MODE_TEMP));
                assertEquals("1.32", row.frequency);
                assertEquals("TEMP " + (40 + i) + ".0°C NET ↓— ↑—", row.bottom);
            }
            device.applyTemperatures(thermal.latest(5000));
            assertTrue(Float.isNaN(device.cpuTempC));
            assertEquals(1320, device.cpuFreqMHz, 0);
        } finally {
            release.countDown();
        }
    }

    @Test public void repeatedTimeoutsBoundWorkerCountAndDropQueuedTicks() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        Semaphore busy = new Semaphore(0);
        AtomicInteger attempts = new AtomicInteger();
        try (LiveSampler<Object, Integer> source = new LiveSampler<>("hung", Object::new, () -> {})) {
            for (int i = 0; i < 200; i++) {
                long now = i * LiveSampler.TIMEOUT_MS;
                source.request(now, r -> {
                    attempts.incrementAndGet();
                    busy.release();
                    stall(release);
                    return 1;
                });
                if (i < 2) await(busy);
                assertNull(source.latest(now));
            }
            assertEquals(2, attempts.get());
        } finally {
            release.countDown();
        }
    }

    @Test public void failureResetAndCloseDiscardOldResults() throws Exception {
        Semaphore ready = new Semaphore(0);
        AtomicInteger ids = new AtomicInteger();
        LiveSampler<Integer, Integer> source = new LiveSampler<>("recover", ids::incrementAndGet, ready::release);
        try {
            source.request(0, id -> id);
            await(ready);
            assertEquals(1, source.latest(0).intValue());
            source.request(1000, id -> { throw new SecurityException("test"); });
            await(ready);
            assertNull(source.latest(1000));
            source.request(2000, id -> id);
            await(ready);
            assertEquals(2, source.latest(2000).intValue());
            source.reset();
            assertNull(source.latest(2010));
            source.request(3000, id -> id);
            await(ready);
            assertEquals(3, source.latest(3000).intValue());
        } finally {
            source.close();
        }
        source.request(4000, id -> id);
        assertNull(source.latest(4000));
        assertEquals(3, ids.get());
    }

    @Test public void ratesRebaseAfterSleepResetOrUnsupportedCountersButKeepRealZeroes() {
        NetworkDisplayReader reader = new NetworkDisplayReader(null);
        assertTrue(Double.isNaN(reader.rates(0, 100, 20).downBytesPerSec));
        NetworkDisplayReader.State steady = reader.rates(1000, 100, 663);
        assertEquals(0, steady.downBytesPerSec, 0);
        assertEquals(643, steady.upBytesPerSec, 0);
        NetworkDisplayReader.State reset = reader.rates(2000, 2, 700);
        assertTrue(Double.isNaN(reset.downBytesPerSec));
        assertEquals(37, reset.upBytesPerSec, 0);
        assertEquals(1000, reader.rates(3000, 1002, -1).downBytesPerSec, 0);
        assertTrue(Double.isNaN(reader.rates(4000, 1102, 750).upBytesPerSec));
        NetworkDisplayReader.State wake = reader.rates(60000, 1000000, 2000);
        assertTrue(Double.isNaN(wake.downBytesPerSec));
        assertTrue(Double.isNaN(wake.upBytesPerSec));
        NetworkDisplayReader.State next = reader.rates(61000, 1001024, 2110);
        assertEquals(1024, next.downBytesPerSec, 0);
        assertEquals(110, next.upBytesPerSec, 0);
    }
}
