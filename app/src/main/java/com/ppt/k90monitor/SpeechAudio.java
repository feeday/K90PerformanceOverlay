package com.ppt.k90monitor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** PCM16 mono. Speech detection uses 20 ms windows and always allows a manual stop. */
final class SpeechAudio {
    static final int SAMPLE_RATE = 16000;
    static final int WINDOW = 320;
    static final int MAX_SECONDS = 45;
    private int active, quiet, frames;
    private double floor = 120;
    private boolean heard;
    boolean feed(short[] samples, int count) {
        long sum = 0;
        for (int i = 0; i < count; i++) sum += (long) samples[i] * samples[i];
        double rms = Math.sqrt(sum / (double) Math.max(count, 1));
        frames++;
        if (rms > Math.max(270, floor * 2.5)) {
            active++;
            quiet = 0;
            if (active >= 4) heard = true;
        } else {
            active = 0;
            quiet++;
            if (!heard) floor = Math.max(55, floor * .94 + rms * .06);
        }
        return heard && quiet >= 65 || !heard && frames >= 500 || frames >= MAX_SECONDS * 50;
    }

    boolean heard() { return heard; }

    static byte[] wav(byte[] pcm, int rate) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(pcm.length + 36).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1);
        b.putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.putInt(0x61746164).putInt(pcm.length).put(pcm);
        return b.array();
    }
}
