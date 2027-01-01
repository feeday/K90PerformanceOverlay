package com.ppt.k90monitor;

import android.content.Context;
import android.net.TrafficStats;
import android.os.SystemClock;

/** Device-wide realtime network throughput. */
public final class NetworkDisplayReader {
    public static final class State {
        public double downBytesPerSec = Double.NaN;
        public double upBytesPerSec = Double.NaN;
    }

    private long lastRx = -1L;
    private long lastTx = -1L;
    private long lastAtMs = -1L;

    public NetworkDisplayReader(Context context) {
        // Keep Context constructor for API compatibility with the overlay service.
    }

    public State read() {
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        return rates(SystemClock.elapsedRealtime(), rx, tx);
    }

    State rates(long now, long rx, long tx) {
        State s = new State();
        long dt = now - lastAtMs;
        if (lastAtMs >= 0 && dt > 0 && dt < LiveSampler.TIMEOUT_MS) {
            if (lastRx >= 0 && rx >= lastRx) s.downBytesPerSec = (rx - lastRx) * 1000.0 / dt;
            if (lastTx >= 0 && tx >= lastTx) s.upBytesPerSec = (tx - lastTx) * 1000.0 / dt;
        }
        // Unsupported or reset counters start a new baseline independently.
        lastRx = rx;
        lastTx = tx;
        lastAtMs = now;
        return s;
    }
}
