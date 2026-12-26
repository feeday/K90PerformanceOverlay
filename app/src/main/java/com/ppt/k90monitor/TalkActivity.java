package com.ppt.k90monitor;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.method.ScrollingMovementMethod;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/** Explicit foreground interaction. No microphone foreground service or background wake word. */
public final class TalkActivity extends UiKit {
    private static final int RECORD = 77;
    private enum State { IDLE, LISTENING, WAITING, SPEAKING }
    private State state = State.IDLE;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<String[]> history = new ArrayList<>();
    private Future<?> job;
    private VoiceProfile profile;
    private VoiceApi api;
    private ReplyPlayer player;
    private SpeechRecognizer recognizer;
    private MicCapture recording;
    private int turn;
    private boolean ready, pending, preview, asking;
    private TextView status, reply;
    private EditText input;
    private Button mic, send, replay;
    private String lastReply = "";

    static Intent intent(Context c, boolean preview) {
        return new Intent(c, TalkActivity.class).putExtra("preview", preview)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS);
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = column();
        scroll.addView(box);
        text(box, "K90 语音助手", 20);
        status = text(box, "正在准备…", 14);
        status.setTextColor(TEAL);
        input = input(box, "说话或在这里输入问题", "");
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setOnEditorActionListener((v, action, e) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            if (state == State.IDLE) sendTyped();
            return true;
        });
        LinearLayout controls = row(box);
        mic = action(controls, "点按说话", true, v -> tap());
        send = action(controls, "发送文字", false, v -> sendTyped());
        reply = text(box, "", 15);
        reply.setTextColor(INK);
        reply.setMinLines(2);
        reply.setMaxLines(7);
        reply.setMovementMethod(new ScrollingMovementMethod());
        reply.setTextIsSelectable(true);
        reply.setSaveEnabled(false);
        text(box, "AI 合成语音 · 关闭清空本次对话", 12);
        LinearLayout bottom = row(box);
        replay = action(bottom, "重播", false, v -> {
            if (!lastReply.isEmpty()) { abort(); speak(lastReply); }
        });
        action(bottom, "设置", false, v -> {
            abort();
            startActivity(new Intent(this, VoiceSettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        });
        action(bottom, "关闭", false, v -> finish());
        setContentView(scroll);
        resize();
        load(getIntent(), saved == null);
    }

    private void resize() {
        int available = getResources().getDisplayMetrics().widthPixels - dp(28);
        getWindow().setLayout(Math.min(Math.max(dp(230), available), dp(390)), WindowManager.LayoutParams.WRAP_CONTENT);
        reply.setMaxLines(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE ? 3 : 7);
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        resize();
    }

    private void load(Intent i, boolean start) {
        pending = false;
        preview = i.getBooleanExtra("preview", false);
        try {
            profile = VoiceStore.load(this);
            profile.validate();
            pending = start;
            show(State.IDLE, "点按说话，或手动输入问题。");
        } catch (Exception e) {
            profile = null;
            show(State.IDLE, "请先在「设置」填写并保存 API 配置。");
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (state == State.LISTENING && !intent.getBooleanExtra("preview", false)) { tap(); return; }
        abort();
        history.clear();
        lastReply = "";
        input.setText("");
        reply.setText("");
        load(intent, true);
        launchWhenReady();
    }

    @Override protected void onResume() {
        super.onResume();
        ready = true;
        launchWhenReady();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) launchWhenReady();
    }

    private void launchWhenReady() {
        if (!pending || !ready || !hasWindowFocus() || isFinishing() || asking) return;
        pending = false;
        if (preview) {
            preview = false;
            lastReply = "你好，我是 K90 语音助手。这是当前的 AI 合成音色。";
            reply.setText(lastReply);
            speak(lastReply);
        } else listen();
    }

    private void show(State next, String message) {
        state = next;
        status.setText(message);
        mic.setEnabled(profile != null);
        mic.setText(next == State.IDLE ? "点按说话" : next == State.LISTENING ? "说完了"
                : next == State.SPEAKING ? "停止播报" : "取消");
        send.setEnabled(next == State.IDLE && profile != null);
        input.setEnabled(next == State.IDLE && profile != null);
        replay.setEnabled(next == State.IDLE && !lastReply.isEmpty() && profile != null);
    }

    private void tap() {
        if (state == State.IDLE) { listen(); return; }
        if (state == State.LISTENING) {
            if (recording != null) recording.finish();
            if (recognizer != null) {
                try { recognizer.stopListening(); }
                catch (RuntimeException ex) { fail("识别服务不可用，请换用 API 转写。"); return; }
            }
            show(State.WAITING, "正在识别…");
            return;
        }
        abort();
        show(State.IDLE, "已停止，可以继续说话。");
    }

    private void listen() {
        if (!ready || profile == null || asking) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            asking = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD);
            return;
        }
        abort();
        input.setText("");
        reply.setText("");
        lastReply = "";
        show(State.LISTENING, "正在听 · 说完自动发送，可点「说完了」结束");
        if (profile.asr == VoiceProfile.SYSTEM) {
            startSystemRecognition(turn);
        } else {
            MicCapture capture = new MicCapture();
            recording = capture;
            run("录音", capture::record, wav -> {
                recording = null;
                show(State.WAITING, "正在转写语音…");
                VoiceApi request = api = new VoiceApi(profile);
                run("转写", () -> request.transcribe(wav), this::ask);
            });
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != RECORD) return;
        asking = false;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            pending = true;
            launchWhenReady();
        } else show(State.IDLE, "未获得录音权限，可以输入文字。");
    }

    private void startSystemRecognition(int id) {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            fail("未找到系统识别服务。可在设置中选择 API 转写，或输入文字。");
            return;
        }
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {
                    if (current(id) && recognizer != null) show(State.WAITING, "正在识别…");
                }
                @Override public void onError(int error) {
                    if (current(id) && recognizer != null)
                        fail("系统识别未成功（" + error + "）。请重试或切换 API 转写。");
                }
                @Override public void onResults(Bundle results) {
                    if (!current(id) || recognizer == null) return;
                    closeRecognizer();
                    String question = best(results);
                    if (question.isEmpty()) fail("没有听清，请再说一次。");
                    else ask(question);
                }
                @Override public void onPartialResults(Bundle results) {
                    if (!current(id) || recognizer == null) return;
                    String text = best(results);
                    if (!text.isEmpty()) input.setText(text);
                }
                @Override public void onEvent(int type, Bundle params) {}
            });
            recognizer.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1));
            main.postDelayed(() -> {
                if (current(id) && recognizer != null) fail("识别超时，请重试或输入文字。");
            }, 45000);
        } catch (RuntimeException ex) { fail("系统识别启动失败，请检查语音服务。"); }
    }

    private static String best(Bundle data) {
        ArrayList<String> values = data == null ? null : data.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return values == null || values.isEmpty() || values.get(0) == null ? "" : values.get(0).trim();
    }

    private void sendTyped() {
        String value = input.getText().toString().trim();
        if (value.isEmpty()) { toast("请输入问题。"); return; }
        if (value.length() > 5000) { toast("问题请控制在 5000 字以内。"); return; }
        abort();
        ask(value);
    }

    private void ask(String question) {
        input.setText(question);
        reply.setText("");
        lastReply = "";
        show(State.WAITING, "正在回答 · " + profile.model);
        List<String[]> context = new ArrayList<>(history);
        VoiceApi request = api = new VoiceApi(profile);
        run("对话", () -> request.chat(question, context), answer -> {
            lastReply = answer;
            reply.setText(answer);
            reply.scrollTo(0, 0);
            history.add(new String[]{question, answer});
            while (history.size() > 4) history.remove(0);
            speak(answer);
        });
    }

    private void speak(String text) {
        int id = turn;
        boolean local = profile.tts == VoiceProfile.SYSTEM;
        int split = text.length();
        if (!local && text.codePointCount(0, text.length()) > 600) {
            split = text.offsetByCodePoints(0, 600);
            for (int i = split - 1; i > split / 2; i--) {
                if ("。！？.!?\n".indexOf(text.charAt(i)) >= 0) { split = i + 1; break; }
            }
        }
        String spoken = text.substring(0, split);
        String remainder = text.substring(split);
        player = new ReplyPlayer(this, error -> {
            if (!current(id)) return;
            player = null;
            if (error.isEmpty() && !remainder.isEmpty()) speak(remainder);
            else show(State.IDLE, !error.isEmpty() ? error : "播报结束 · 可继续追问");
        });
        if (local) {
            show(State.SPEAKING, "正在播报 · 系统语音");
            try { player.system(profile, spoken); }
            catch (RuntimeException e) { fail("无法启动系统朗读。"); }
        } else {
            show(State.WAITING, "正在合成语音…");
            VoiceApi request = api = new VoiceApi(profile);
            run("语音合成", () -> request.speech(spoken), data -> {
                show(State.SPEAKING, "正在播报 · AI 合成语音");
                try { player.audio(data, profile.tts == VoiceProfile.REALTIME ? profile.speed / 100f : 1f); }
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

    private boolean current(int id) { return id == turn && ready && !isFinishing() && !isDestroyed(); }

    private void closeRecognizer() {
        SpeechRecognizer r = recognizer;
        recognizer = null;
        if (r != null) try { r.destroy(); } catch (RuntimeException ignored) { }
    }

    private void fail(String message) { abort(); show(State.IDLE, message); }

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

    @Override protected void onPause() {
        ready = false;
        if (state != State.IDLE) {
            abort();
            show(State.IDLE, "已暂停，请点击话筒重新开始。");
        }
        super.onPause();
    }

    @Override protected void onStop() {
        if (!asking) pending = false;
        super.onStop();
    }

    @Override protected void onDestroy() {
        abort();
        worker.shutdownNow();
        history.clear();
        super.onDestroy();
    }
}
