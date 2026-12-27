package com.ppt.k90monitor;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Package Realtime speech output for Android playback. */
final class SpeechAudio {
    static byte[] wav(byte[] pcm, int rate) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(pcm.length + 36).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1);
        b.putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.putInt(0x61746164).putInt(pcm.length).put(pcm);
        return b.array();
    }
}
