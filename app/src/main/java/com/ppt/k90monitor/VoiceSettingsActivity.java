package com.ppt.k90monitor;

import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.ppt.k90monitor.VoiceProfile.*;

public final class VoiceSettingsActivity extends UiKit {
    private EditText base, key, model, prompt, audioBase, audioKey, asrModel, speechModel, voice;
    private EditText liveModel, liveVoice, douApp, douKey, speaker, resource;
    private Spinner asr, tts;
    private LinearLayout proxy, audio, recognition, compatible, realtime, dou, douTone, local;
    private TextView localName;
    private SeekBar speed, pitch;
    private String systemVoice;
    private TextToSpeech engine;
    private final MicSetup micSetup = new MicSetup(this, this::refreshMic);
    private TextView micInfo, previewStatus, sampleReply;
    private EditText sample;
    private VoiceSession preview;
    private Button audition;
    private boolean playing;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        VoiceProfile p;
        try { p = VoiceStore.load(this); }
        catch (Exception e) {
            p = new VoiceProfile();
            toast("无法解密旧配置，请清除后重新填写密钥。");
        }
        LinearLayout root = column();
        text(root, "悬浮话筒", 22);
        micInfo = text(root, "", 13);
        ScrollView scroll = new ScrollView(this);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout form = section(scroll);
        text(form, "对话服务", 17);
        text(form, "默认使用 OpenAI。接入第三方代理请先设置地址和模型，再填对应密钥。ChatGPT 会员和 API 分开计费。", 13);
        action(form, "模型与代理地址", false, v -> visible(proxy, proxy.getVisibility() != View.VISIBLE));
        proxy = section(form);
        base = field(proxy, "API 地址 · 支持完整路径或 /v1", p.base);
        model = field(proxy, "对话模型", p.model);
        action(proxy, "恢复 OpenAI 默认地址和模型", false, v -> {
            base.setText(OFFICIAL);
            model.setText(DEFAULT_CHAT);
        });
        visible(proxy, !p.base.equals(OFFICIAL) || !p.model.equals(DEFAULT_CHAT));
        key = secret(form, "对话 API Key", p.key);
        prompt = field(proxy, "对话提示词", p.prompt);
        prompt.setSingleLine(false);
        prompt.setMaxLines(4);

        text(form, "输入与回复", 17);
        text(form, "点击悬浮话筒即开始本次录音。使用云端输入时，录音会发给下方选择的转写服务。", 13);
        asr = choices(form, new String[]{"输入 · 手机系统识别", "输入 · OpenAI 兼容转写", "输入 · 豆包极速识别"}, p.asr);
        tts = choices(form, new String[]{"回复 · 手机系统朗读", "回复 · 第三方兼容语音 API", "回复 · 豆包语音", "回复 · OpenAI Realtime"}, p.tts);
        text(form, "遇到系统识别错误 5，选「OpenAI 兼容转写」或「豆包极速识别」。仅支持文字聊天的代理需要另配语音服务。", 13);
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this))
                text(form, "未检测到默认识别服务，建议使用 API 转写。", 13).setTextColor(0xff9b4c12);
        } catch (RuntimeException ignored) { }
        local = section(form);
        systemVoice = p.systemVoice;
        localName = text(local, "", 13);
        showLocalName();
        action(local, "选择本机音色", false, v -> chooseLocal());
        pitch = slider(local, "音调", p.pitch);

        audio = section(form);
        text(audio, "兼容语音接口", 16);
        text(audio, "下两项留空时复用对话地址和密钥。切换到独立语音服务时请填该服务的地址和密钥。", 13);
        audioBase = field(audio, "语音 API 地址（可选）", p.audioBase);
        audioKey = secret(audio, "独立语音 API Key（可选）", p.audioKey);
        recognition = section(audio);
        asrModel = field(recognition, "转写模型", p.asrModel);
        text(recognition, "需要支持 /audio/transcriptions。OpenAI 可用 gpt-transcribe，第三方请按实际支持的模型填写，例如 whisper-1。", 13);
        compatible = section(audio);
        text(compatible, "适用于提供 /audio/speech 的代理。OpenAI 官方语音建议选 Realtime。", 13);
        speechModel = field(compatible, "语音模型", p.speechModel);
        voice = field(compatible, "音色名称或 ID", p.voice);
        realtime = section(audio);
        liveModel = field(realtime, "Realtime 模型", p.liveModel);
        liveVoice = field(realtime, "音色，例如 marin 或 cedar", p.liveVoice);
        text(realtime, "需要服务支持 Realtime WebSocket。此选项只将回复文字交给语音模型。", 13);

        dou = section(form);
        text(dou, "豆包语音", 16);
        text(dou, "新版只填豆包语音 API Key。旧版填写 Access Token 和 App ID。识别与合成需分别开通，极速识别仅适用于已开通的账号。", 13);
        douKey = secret(dou, "语音 API Key 或旧版 Access Token", p.douKey);
        douApp = field(dou, "旧版 App ID（新版留空）", p.douApp);
        douTone = section(dou);
        speaker = field(douTone, "音色 ID", p.speaker);
        resource = field(douTone, "语音资源 ID", p.resource);
        action(douTone, "恢复豆包默认音色", false, v -> {
            speaker.setText(DEFAULT_DOU);
            resource.setText("seed-tts-2.0");
        });
        speed = slider(form, "语速", p.speed);
        text(form, "点击话筒才收音。系统语音由本机引擎处理，可能联网。API 转写发送录音，对话发送文字及本次最多 4 轮上下文，云端播报发送回复文字。声音由 AI 合成。请只使用可信服务，调用可能产生费用。", 13);
        text(form, "文字测试（可选）", 16);
        sample = input(form, "输入问题，点下方按钮试用对话和朗读", "");
        sample.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        action(form, "保存并发送测试问题", false, v -> {
            String question = val(sample);
            if (!VoiceInput.valid(question)) { toast("请输入有效问题，最多 5000 字。"); return; }
            tryVoice(question);
        });
        sampleReply = text(form, "", 14);
        sampleReply.setTextIsSelectable(true);
        sampleReply.setSaveEnabled(false);
        action(form, "清除语音设置与密钥", false, v -> new AlertDialog.Builder(this)
                .setMessage("删除本机保存的语音设置和全部 API 密钥？")
                .setNegativeButton("取消", null).setPositiveButton("清除", (dialog, which) -> {
                    stopService(new Intent(this, MicOverlayService.class));
                    VoiceStore.clear(this);
                    finish();
                }).show());

        base.addTextChangedListener(clearWhenAddressChanges(key));
        base.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            public void afterTextChanged(Editable text) {
                if (val(audioBase).isEmpty() && audioKey.length() > 0) audioKey.setText("");
            }
        });
        audioBase.addTextChangedListener(clearWhenAddressChanges(audioKey));
        AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> v, View child, int position, long id) { sync(); }
            @Override public void onNothingSelected(AdapterView<?> v) { }
        };
        asr.setOnItemSelectedListener(listener);
        tts.setOnItemSelectedListener(listener);
        sync();
        previewStatus = text(root, "", 13);
        previewStatus.setVisibility(View.GONE);
        LinearLayout actions = row(root);
        action(actions, "保存", false, v -> { if (save()) finish(); });
        audition = action(actions, "保存并试听", false, v -> {
            if (playing) stopPreview();
            else tryVoice("");
        });
        action(actions, "保存并开启", true, v -> {
            stopPreview();
            if (save()) micSetup.enable();
        });
        setContentView(root);
    }

    private TextWatcher clearWhenAddressChanges(EditText secret) {
        return new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            public void afterTextChanged(Editable value) {
                if (secret.length() > 0) {
                    secret.setText("");
                    toast("地址已变化，请填写对应的密钥。");
                }
            }
        };
    }

    private void sync() {
        int input = asr.getSelectedItemPosition(), output = tts.getSelectedItemPosition();
        visible(audio, input == COMPAT || output == COMPAT || output == REALTIME);
        visible(recognition, input == COMPAT);
        visible(compatible, output == COMPAT);
        visible(realtime, output == REALTIME);
        visible(dou, input == DOUBAO || output == DOUBAO);
        visible(douTone, output == DOUBAO);
        visible(local, output == SYSTEM);
    }

    private void refreshMic() {
        if (isDestroyed() || isFinishing() || micInfo == null) return;
        String error = MicOverlayService.lastError;
        String status = MicOverlayService.running ? "已开启 · 轻触话筒直接说话，停顿自动发送" : "首次开启需授权悬浮窗和麦克风，待机不收音";
        micInfo.setText(error.isEmpty() ? status : "上次提示 · " + error);
        micInfo.setTextColor(error.isEmpty() ? TEAL : 0xff9b4c12);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshMic();
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) micSetup.whenVisible();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        micSetup.onPermission(code, results);
    }

    private void stopPreview() {
        if (preview != null) preview.close();
        preview = null;
        playing = false;
        audition.setText("保存并试听");
        previewStatus.setVisibility(View.GONE);
    }

    private void tryVoice(String question) {
        stopPreview();
        if (!save()) return;
        try {
            preview = new VoiceSession(this, VoiceStore.load(this), new VoiceSession.Listener() {
                @Override public void status(VoiceSession.State state, String message) {
                    playing = state == VoiceSession.State.SPEAKING || state == VoiceSession.State.WAITING;
                    audition.setText(playing ? "停止试听" : "保存并试听");
                    previewStatus.setText(state == VoiceSession.State.IDLE ? "试听完成" : message);
                    previewStatus.setVisibility(View.VISIBLE);
                }
                @Override public void answer(String text) { sampleReply.setText(text); }
            });
            sampleReply.setText("");
            preview.test(question);
        } catch (Exception e) { toast("无法载入语音配置。"); }
    }

    @Override protected void onPause() {
        stopPreview();
        super.onPause();
    }

    private boolean save() {
        VoiceProfile p = new VoiceProfile();
        p.base = val(base); p.model = val(model); p.key = val(key); p.prompt = val(prompt);
        p.asr = asr.getSelectedItemPosition(); p.tts = tts.getSelectedItemPosition();
        p.audioBase = val(audioBase); p.audioKey = val(audioKey);
        p.asrModel = val(asrModel); p.speechModel = val(speechModel); p.voice = val(voice);
        p.liveModel = val(liveModel); p.liveVoice = val(liveVoice);
        p.douKey = val(douKey); p.douApp = val(douApp);
        p.speaker = val(speaker); p.resource = val(resource); p.systemVoice = systemVoice;
        p.speed = speed.getProgress() + 60; p.pitch = pitch.getProgress() + 60;
        try {
            VoiceStore.save(this, p);
            MicOverlayService.lastError = "";
            if (MicOverlayService.running) {
                // Replace the whole session so credentials and conversation never cross providers.
                try { startService(new Intent(this, MicOverlayService.class)); }
                catch (RuntimeException e) { stopService(new Intent(this, MicOverlayService.class)); }
            }
            refreshMic();
            return true;
        }
        catch (IllegalArgumentException e) { toast(e.getMessage()); }
        catch (Exception e) { toast("系统密钥库不可用，配置未保存。"); }
        return false;
    }

    private void showLocalName() { localName.setText(systemVoice.isEmpty() ? "系统默认中文音色" : systemVoice); }
    private void chooseLocal() {
        if (engine != null) { engine.shutdown(); engine = null; }
        engine = new TextToSpeech(this, status -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || engine == null) return;
            if (status != TextToSpeech.SUCCESS) { toast("请安装并启用系统文字转语音引擎。"); return; }
            Set<Voice> voices = engine.getVoices();
            List<String> options = new ArrayList<>();
            options.add("系统默认中文音色");
            if (voices != null) for (Voice v : voices) if (v.getLocale().getLanguage().equals("zh")) options.add(v.getName());
            if (voices != null) for (Voice v : voices) if (!v.getLocale().getLanguage().equals("zh")) options.add(v.getName());
            new AlertDialog.Builder(this).setTitle("选择本机音色").setItems(options.toArray(new String[0]), (d, i) -> {
                systemVoice = i == 0 ? "" : options.get(i);
                showLocalName();
            }).show();
        }));
    }

    private static String val(EditText e) { return e.getText().toString().trim(); }
    private static void visible(View v, boolean on) { v.setVisibility(on ? View.VISIBLE : View.GONE); }
    private LinearLayout section(android.view.ViewGroup parent) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        parent.addView(l, -1, -2);
        return l;
    }

    private EditText field(LinearLayout parent, String title, String value) {
        text(parent, title, 13);
        EditText e = input(parent, title, value);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return e;
    }

    private EditText secret(LinearLayout parent, String title, String value) {
        EditText e = field(parent, title, value);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        return e;
    }

    private Spinner choices(LinearLayout parent, String[] items, int selection) {
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selection);
        parent.addView(spinner, new LinearLayout.LayoutParams(-1, dp(50)));
        return spinner;
    }

    private SeekBar slider(LinearLayout parent, String label, int value) {
        TextView readout = text(parent, label + "  " + value + "%", 13);
        SeekBar bar = new SeekBar(this);
        bar.setMax(90);
        bar.setProgress(value - 60);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int i, boolean user) { readout.setText(label + "  " + (i + 60) + "%"); }
            @Override public void onStartTrackingTouch(SeekBar b) { }
            @Override public void onStopTrackingTouch(SeekBar b) { }
        });
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(36)));
        return bar;
    }

    @Override protected void onDestroy() {
        if (engine != null) engine.shutdown();
        super.onDestroy();
    }
}
