package com.ppt.k90monitor;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaDataSource;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

/** One reply, owned and stopped by the current voice session. No persistent recording or playback files. */
final class ReplyPlayer {
    private final Context context;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Consumer<String> finished;
    private final AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final AudioManager manager;
    private AudioFocusRequest focus;
    private TextToSpeech engine;
    private MediaPlayer player;
    private boolean released;

    ReplyPlayer(Context context, Consumer<String> finished) {
        this.context = context;
        this.finished = finished;
        manager = context.getSystemService(AudioManager.class);
    }

    private boolean audioFocus() {
        focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs).setOnAudioFocusChangeListener(change -> {
                    if (change < 0) finish("播报被其他声音打断。");
                }, ui).build();
        if (manager != null && manager.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return true;
        finish("暂时无法播放声音，可稍后重播。");
        return false;
    }

    void system(VoiceProfile profile, String text) {
        engine = new TextToSpeech(context, result -> ui.post(() -> {
            if (released) return;
            try {
                if (result != TextToSpeech.SUCCESS) { finish("系统朗读不可用，请安装语音引擎或改用豆包语音。"); return; }
                engine.setAudioAttributes(attrs);
                int language = engine.setLanguage(Locale.SIMPLIFIED_CHINESE);
                boolean selected = false;
                if (!profile.systemVoice.isEmpty()) {
                    Set<Voice> voices = engine.getVoices();
                    if (voices != null) for (Voice v : voices) if (profile.systemVoice.equals(v.getName())) {
                        selected = engine.setVoice(v) == TextToSpeech.SUCCESS;
                        break;
                    }
                }
                if (!selected && language < 0) { finish("缺少中文朗读音色，请安装中文语音包或选择其他服务。"); return; }
                engine.setPitch(profile.pitch / 100f);
                engine.setSpeechRate(profile.speed / 100f);
                engine.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {}
                    @Override public void onDone(String id) { if ("last".equals(id)) finish(""); }
                    @Override public void onError(String id) { finish("系统朗读失败，请检查语音引擎和音色。"); }
                });
                if (!audioFocus()) return;
                int limit = TextToSpeech.getMaxSpeechInputLength() - 1;
                for (int start = 0; start < text.length();) {
                    int end = Math.min(text.length(), start + limit);
                    if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
                    if (engine.speak(text.substring(start, end), start == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                            null, end == text.length() ? "last" : "part" + start) == TextToSpeech.ERROR) {
                        finish("系统朗读失败。"); break;
                    }
                    start = end;
                }
            } catch (RuntimeException e) { finish("系统语音引擎不可用。"); }
        }));
    }

    void audio(byte[] bytes, float speed) throws Exception {
        player = new MediaPlayer();
        player.setAudioAttributes(attrs);
        player.setDataSource(new MediaDataSource() {
            @Override public int readAt(long position, byte[] buffer, int offset, int size) {
                if (position < 0 || position >= bytes.length) return -1;
                int n = Math.min(bytes.length - (int) position, size);
                System.arraycopy(bytes, (int) position, buffer, offset, n);
                return n;
            }
            @Override public long getSize() { return bytes.length; }
            @Override public void close() {}
        });
        player.setOnPreparedListener(mp -> {
            if (released) return;
            try {
                if (!audioFocus()) return;
                if (speed != 1) mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed));
                mp.start();
            } catch (RuntimeException e) { finish("音频播放失败。"); }
        });
        player.setOnCompletionListener(mp -> finish(""));
        player.setOnErrorListener((mp, what, extra) -> { finish("音频无法播放，请检查语音服务输出格式。"); return true; });
        player.prepareAsync();
    }

    private void finish(String error) {
        ui.post(() -> {
            if (released) return;
            release();
            finished.accept(error);
        });
    }

    void release() {
        if (released) return;
        released = true;
        ui.removeCallbacksAndMessages(null);
        if (player != null) try { player.release(); } catch (RuntimeException ignored) { }
        if (engine != null) {
            try { engine.stop(); } catch (RuntimeException ignored) { }
            try { engine.shutdown(); } catch (RuntimeException ignored) { }
        }
        if (manager != null && focus != null) try { manager.abandonAudioFocusRequest(focus); }
        catch (RuntimeException ignored) { }
    }
}
