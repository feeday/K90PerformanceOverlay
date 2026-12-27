package com.ppt.k90monitor;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.ByteArrayOutputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static com.ppt.k90monitor.SpeechAudio.SAMPLE_RATE;
import static com.ppt.k90monitor.SpeechAudio.WINDOW;

/** Short in-memory recording, created only on a user tap while the microphone service is active. */
final class MicCapture {
    private volatile boolean finish, cancelled;
    void finish() { finish = true; }
    void cancel() { cancelled = true; }

    @android.annotation.SuppressLint("MissingPermission")
    private AudioRecord open(int channel, int encoding, int size) throws VoiceApi.Failure {
        for (int source : new int[]{MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC}) {
            if (cancelled || finish) break;
            AudioRecord candidate = null;
            boolean started = false;
            try {
                candidate = new AudioRecord(source, SAMPLE_RATE, channel, encoding, size);
                if (candidate.getState() != AudioRecord.STATE_INITIALIZED || cancelled || finish) continue;
                candidate.startRecording();
                started = candidate.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
                if (started) return candidate;
            } catch (SecurityException denied) {
                throw new VoiceApi.Failure("系统拒绝收音，请检查麦克风与录音权限。");
            } catch (RuntimeException unavailable) {
                // Some vendor audio stacks do not support the voice-recognition capture preset.
            } finally {
                if (!started && candidate != null) candidate.release();
            }
        }
        throw new VoiceApi.Failure("话筒未启动，请检查麦克风权限和占用。");
    }

    byte[] record() throws Exception {
        if (cancelled) throw new InterruptedIOException();
        int channel = AudioFormat.CHANNEL_IN_MONO, encoding = AudioFormat.ENCODING_PCM_16BIT;
        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE, channel, encoding);
        if (min <= 0) throw new VoiceApi.Failure("设备不支持 16 kHz 录音，请改用系统识别。");
        AudioRecord mic = open(channel, encoding, Math.max(min * 2, WINDOW * 8));
        try {
            if (cancelled) throw new InterruptedIOException();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            short[] samples = new short[WINDOW];
            ByteBuffer bytes = ByteBuffer.allocate(WINDOW * 2).order(ByteOrder.LITTLE_ENDIAN);
            SpeechAudio detector = new SpeechAudio();
            while (!finish && !cancelled && !Thread.currentThread().isInterrupted()) {
                int n = mic.read(samples, 0, WINDOW, AudioRecord.READ_BLOCKING);
                if (n <= 0) throw new VoiceApi.Failure("录音中断，请检查麦克风。");
                bytes.clear();
                for (int i = 0; i < n; i++) bytes.putShort(samples[i]);
                data.write(bytes.array(), 0, n * 2);
                if (detector.feed(samples, n)) break;
            }
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            if (data.size() < SAMPLE_RATE / 3 || !detector.heard())
                throw new VoiceApi.Failure("未检测到说话声，请检查麦克风开关、占用与录音权限。");
            return SpeechAudio.wav(data.toByteArray(), SAMPLE_RATE);
        } finally {
            try { if (mic.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) mic.stop(); }
            finally { mic.release(); }
        }
    }
}
