package com.ppt.k90monitor;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Main-thread state machine shared by the floating button and the optional inline voice test.
 *  Recording starts exclusively from a tap, never on service startup or at the end of playback. */
final class VoiceSession {
    enum State { IDLE, LISTENING, WAITING, SPEAKING, ERROR }
    interface Listener {
        void status(State state, String message);
        default void answer(String text) { }
    }

    private final Context context;
    private final VoiceProfile profile;
    private final Listener listener;
    private final okhttp3.OkHttpClient client;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<String[]> history = new ArrayList<>();
    private Future<?> job;
    private VoiceApi api;
    private ReplyPlayer player;
    private SpeechRecognizer recognizer;
    private MicCapture recording;
    private State state = State.IDLE;
    private int turn;
    private boolean closed;

    VoiceSession(Context context, VoiceProfile profile, Listener listener) {
        this(context, profile, listener, VoiceApi.HTTP);
    }

    VoiceSession(Context context, VoiceProfile profile, Listener listener, okhttp3.OkHttpClient client) {
        this.client = client;
        this.context = context;
        this.profile = profile;
        this.listener = listener;
    }

    private void show(State next, String message) {
        state = next;
        listener.status(next, message);
    }

    void tap() {
        if (closed) return;
        if (state == State.LISTENING) {
            show(State.WAITING, "正在识别…");
            if (recording != null) recording.finish();
            if (recognizer != null) {
                try { recognizer.stopListening(); }
                catch (RuntimeException ex) { fail("系统识别服务不可用，请换用 API 转写。"); }
            }
            return;
        }
        if (state == State.WAITING || state == State.SPEAKING) {
            stop(false);
            return;
        }
        abort();
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            fail("录音未授权，请在主界面重新开启话筒。");
            return;
        }
        show(State.LISTENING, "正在听 · 说完自动发送，再点可提前结束");
        int id = turn;
        main.postDelayed(() -> {
            if (current(id) && (recording != null || recognizer != null)) fail("收音超时，请重试。");
        }, 50000);
        if (profile.asr == VoiceProfile.SYSTEM) {
            boolean onDevice = false;
            if (Build.VERSION.SDK_INT >= 31) try {
                onDevice = SpeechRecognizer.isOnDeviceRecognitionAvailable(context);
            } catch (RuntimeException ignored) { }
            startRecognizer(id, onDevice);
        } else {
            MicCapture capture = recording = new MicCapture();
            run("录音", capture::record, wav -> {
                recording = null;
                show(State.WAITING, "正在转写…");
                VoiceApi request = api = new VoiceApi(profile, client);
                run("转写", () -> request.transcribe(wav), this::ask);
            });
        }
    }

    private void startRecognizer(int id, boolean onDevice) {
        if (!current(id) || state != State.LISTENING) return;
        try {
            if (!onDevice && !SpeechRecognizer.isRecognitionAvailable(context)) {
                fail("没有系统识别服务，请在语音设置里选择兼容转写或豆包识别。");
                return;
            }
            SpeechRecognizer active = recognizer = onDevice && Build.VERSION.SDK_INT >= 31
                    ? SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    : SpeechRecognizer.createSpeechRecognizer(context);
            active.setRecognitionListener(new RecognitionListener() {
                private boolean started;
                private boolean valid() { return current(id) && recognizer == active; }
                @Override public void onReadyForSpeech(Bundle params) { }
                @Override public void onBeginningOfSpeech() { started = true; }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() {
                    if (valid()) show(State.WAITING, "正在识别…");
                }
                @Override public void onError(int error) {
                    if (!valid()) return;
                    boolean alternate = onDevice && !started && state == State.LISTENING
                            && (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                            || error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                            || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                            || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED);
                    if (alternate) {
                        closeRecognizer();
                        startRecognizer(id, false);
                    } else if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                        fail("系统识别服务缺少录音权限，请检查权限或换用 API 转写。");
                    } else if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        fail("没有听清，请靠近话筒再试一次。");
                    } else {
                        fail("系统识别错误 " + error + "，请在语音设置改选兼容转写或豆包识别。");
                    }
                }
                @Override public void onResults(Bundle results) {
                    if (!valid()) return;
                    closeRecognizer();
                    String question = VoiceInput.best(results == null ? null
                            : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION));
                    if (question.isEmpty()) fail("系统未返回有效语音，请重试或改用 API 转写。");
                    else ask(question);
                }
                @Override public void onPartialResults(Bundle results) { }
                @Override public void onEvent(int type, Bundle params) { }
            });
            active.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3));
        } catch (RuntimeException ex) {
            closeRecognizer();
            if (onDevice) startRecognizer(id, false);
            else fail("系统识别启动失败，请换用兼容转写或豆包识别。");
        }
    }

    void test(String question) {
        if (closed) return;
        abort();
        if (question.isEmpty()) speak("你好，我是 K90 语音助手。这是当前的 AI 合成音色。");
        else ask(question);
    }

    private void ask(String question) {
        if (!VoiceInput.valid(question)) { fail("没有听清问题，请重新说话。"); return; }
        show(State.WAITING, "正在回答…");
        List<String[]> context = new ArrayList<>(history);
        VoiceApi request = api = new VoiceApi(profile, client);
        run("对话", () -> request.chat(question, context), answer -> {
            history.add(new String[]{question, answer});
            while (history.size() > 4) history.remove(0);
            listener.answer(answer);
            speak(answer);
        });
    }

    private void speak(String text) {
        int id = turn;
        boolean local = profile.tts == VoiceProfile.SYSTEM;
        int split = local ? text.length() : VoiceInput.chunk(text);
        String spoken = text.substring(0, split);
        String remainder = text.substring(split);
        ReplyPlayer output = player = new ReplyPlayer(context, error -> {
            if (!current(id)) return;
            player = null;
            if (!error.isEmpty()) fail(error);
            else if (!remainder.isEmpty()) speak(remainder);
            else { abort(); show(State.IDLE, "播报结束 · 点话筒继续追问"); }
        });
        main.postDelayed(() -> {
            if (current(id) && player == output) fail("播报超时，请检查所选语音服务。");
        }, 300000);
        if (local) {
            show(State.SPEAKING, "正在播报 · 点按停止");
            try { output.system(profile, spoken); }
            catch (RuntimeException e) { fail("无法启动系统朗读，请检查中文语音包。"); }
        } else {
            show(State.WAITING, "正在合成语音…");
            VoiceApi request = api = new VoiceApi(profile, client);
            run("语音合成", () -> request.speech(spoken), data -> {
                show(State.SPEAKING, "AI 合成语音 · 点按停止");
                try { output.audio(data, profile.tts == VoiceProfile.REALTIME ? profile.speed / 100f : 1f); }
                catch (Exception e) { fail("无法播放返回的语音，请检查输出格式。"); }
            });
        }
    }

    private <T> void run(String stage, Callable<T> work, Consumer<T> done) {
        int id = turn;
        job = worker.submit(() -> {
            try {
                T value = work.call();
                main.post(() -> { if (current(id)) done.accept(value); });
            } catch (Exception e) {
                String reason = e instanceof VoiceApi.Failure ? e.getMessage()
                        : e instanceof IOException ? stage + "连接失败，请检查网络和服务地址。"
                        : stage + "失败，请检查权限、服务及返回格式。";
                main.post(() -> { if (current(id)) fail(reason); });
            }
        });
    }

    private boolean current(int id) { return id == turn && !closed; }

    private void closeRecognizer() {
        SpeechRecognizer r = recognizer;
        recognizer = null;
        if (r != null) try { r.destroy(); } catch (RuntimeException ignored) { }
    }

    private void fail(String message) { abort(); show(State.ERROR, message); }

    private void abort() {
        turn++;
        main.removeCallbacksAndMessages(null);
        if (recording != null) recording.cancel();
        recording = null;
        closeRecognizer();
        if (api != null) api.cancel();
        api = null;
        if (job != null) job.cancel(true);
        job = null;
        if (player != null) player.release();
        player = null;
    }

    void stop(boolean forget) {
        abort();
        if (forget) history.clear();
        show(State.IDLE, "已停止 · 待机不收音");
    }

    void close() {
        closed = true;
        abort();
        worker.shutdownNow();
        history.clear();
    }
}
