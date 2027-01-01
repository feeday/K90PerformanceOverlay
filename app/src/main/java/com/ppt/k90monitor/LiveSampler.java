package com.ppt.k90monitor;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A single source of live readings. Only the owner thread starts, accepts or drops
 * samples. A worker can request a redraw, but cannot publish a value itself.
 */
final class LiveSampler<R, T> implements AutoCloseable {
    static final long TIMEOUT_MS = 3000;
    private final ThreadPoolExecutor workers;
    private final Supplier<R> newReader;
    private final Runnable ready;
    private R reader;
    private FutureTask<T> pending;
    private long started, sampled;
    private T value;

    LiveSampler(String name, Supplier<R> newReader, Runnable ready) {
        this.newReader = newReader;
        this.ready = ready;
        // A kernel read may ignore interrupts. Allow one replacement, never queue
        // ticks or let a permanently blocked driver create an unbounded thread list.
        workers = new ThreadPoolExecutor(0, 2, 15, TimeUnit.SECONDS,
                new SynchronousQueue<>(), task -> new Thread(task, "overlay-" + name));
    }

    void request(long now, Function<R, T> read) {
        latest(now);
        if (pending != null || workers.isShutdown()) return;
        if (reader == null) reader = newReader.get();
        R source = reader;
        started = now;
        pending = new FutureTask<>(() -> read.apply(source)) {
            @Override protected void done() {
                if (!isCancelled()) ready.run();
            }
        };
        try {
            workers.execute(pending);
        } catch (RejectedExecutionException busy) {
            // Both slots are busy. Retry on the next tick when one becomes free.
            pending = null;
        }
    }

    T latest(long now) {
        if (pending != null && now - started >= TIMEOUT_MS) {
            reset();
        } else if (pending != null && pending.isDone()) {
            try {
                value = pending.get();
                sampled = started;
                pending = null;
            } catch (ExecutionException failed) {
                reset();
            } catch (InterruptedException interrupted) {
                reset();
                Thread.currentThread().interrupt();
            }
        }
        if (now - sampled >= TIMEOUT_MS) value = null;
        return value;
    }

    void reset() {
        if (pending != null) pending.cancel(true);
        pending = null;
        // A timed-out worker must never share counters with the next request.
        reader = null;
        value = null;
    }

    @Override public void close() {
        reset();
        workers.shutdownNow();
    }
}
