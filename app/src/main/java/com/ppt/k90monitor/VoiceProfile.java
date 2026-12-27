package com.ppt.k90monitor;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;

/** Connection choices are explicit. Never forward a chat credential to a separate speech host. */
final class VoiceProfile {
    static final String OFFICIAL = "https://api.openai.com/v1";
    static final String DEFAULT_CHAT = "gpt-5-mini";
    static final String DEFAULT_DOU = "zh_female_vv_uranus_bigtts";
    static final int SYSTEM = 0, COMPAT = 1, DOUBAO = 2, REALTIME = 3;
    String base = OFFICIAL, key = "", model = DEFAULT_CHAT;
    String prompt = "你是手机语音助手，使用用户说话的语言自然回答，尽量在 150 字内说清要点，不使用 Markdown。";
    // New setups explicitly show API input. Previously saved system recognition stays system-only.
    int asr = COMPAT, tts;
    String audioBase = "", audioKey = "", asrModel = "gpt-transcribe";
    String speechModel = "gpt-4o-mini-tts", voice = "coral", systemVoice = "";
    String liveModel = "gpt-realtime-2.1-mini", liveVoice = "marin";
    String douKey = "", douApp = "", speaker = DEFAULT_DOU, resource = "seed-tts-2.0";
    int speed = 100, pitch = 100;

    VoiceProfile() {}
    VoiceProfile(JSONObject o) {
        base = o.optString("base", base);
        key = o.optString("key");
        model = o.optString("model", model);
        prompt = o.optString("prompt", prompt);
        asr = o.optInt("asr");
        tts = o.optInt("tts");
        audioBase = o.optString("audioBase");
        audioKey = o.optString("audioKey");
        asrModel = o.optString("asrModel", asrModel);
        speechModel = o.optString("speechModel", speechModel);
        voice = o.optString("voice", voice);
        liveModel = o.optString("liveModel", liveModel);
        liveVoice = o.optString("liveVoice", liveVoice);
        systemVoice = o.optString("systemVoice");
        douKey = o.optString("douKey");
        douApp = o.optString("douApp");
        speaker = o.optString("speaker", speaker);
        resource = o.optString("resource", resource);
        speed = o.optInt("speed", speed);
        pitch = o.optInt("pitch", pitch);
    }

    JSONObject json() throws JSONException {
        return new JSONObject().put("base", base).put("key", key).put("model", model).put("prompt", prompt)
                .put("asr", asr).put("tts", tts).put("audioBase", audioBase).put("audioKey", audioKey)
                .put("asrModel", asrModel).put("speechModel", speechModel).put("voice", voice)
                .put("liveModel", liveModel).put("liveVoice", liveVoice).put("systemVoice", systemVoice)
                .put("douKey", douKey).put("douApp", douApp).put("speaker", speaker)
                .put("resource", resource).put("speed", speed).put("pitch", pitch);
    }

    static String normalize(String url) {
        String trimmed = url.trim();
        URI uri;
        try { uri = URI.create(trimmed); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("请检查 API 地址。"); }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null ||
                uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() > 65535 || uri.getPort() == 0)
            throw new IllegalArgumentException("请输入 HTTPS 地址，密钥请填在独立输入框中。");
        while (trimmed.endsWith("/")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        if (uri.getPath().matches("/*")) trimmed += "/v1";
        return trimmed;
    }

    static String root(String address) {
        return normalize(address).replaceFirst("/(chat/completions|responses|audio/transcriptions|audio/speech|realtime)$", "");
    }

    String chatURL() {
        String url = normalize(base);
        return url.endsWith("/chat/completions") || url.endsWith("/responses") ? url : url + "/chat/completions";
    }

    String audioRoot() { return root(audioBase.isEmpty() ? base : audioBase); }
    String speechKey() {
        if (!audioKey.isEmpty()) return audioKey;
        if (!audioBase.isEmpty() && !audioRoot().equals(root(base)))
            throw new IllegalArgumentException("独立语音地址需要独立的语音 API Key。");
        return key;
    }

    static void credential(String text, String label) {
        if (text.isEmpty() || !text.matches("[!-~]+")) throw new IllegalArgumentException("请检查" + label + "。");
    }

    void validate() {
        chatURL();
        if (asr < SYSTEM || asr > DOUBAO || tts < SYSTEM || tts > REALTIME)
            throw new IllegalArgumentException("请重新选择语音输入和回复方式。");
        credential(key, "对话 API Key");
        if (model.trim().isEmpty()) throw new IllegalArgumentException("请填写对话模型。");
        if (asr == COMPAT || tts == COMPAT || tts == REALTIME) {
            audioRoot();
            credential(speechKey(), "语音 API Key");
        }
        if (asr == COMPAT && asrModel.isEmpty()) throw new IllegalArgumentException("请填写转写模型。");
        if (tts == COMPAT && (voice.isEmpty() || speechModel.isEmpty())) throw new IllegalArgumentException("请填写语音模型和音色。");
        if (tts == REALTIME && (liveModel.isEmpty() || liveVoice.isEmpty())) throw new IllegalArgumentException("请填写 Realtime 模型和音色。");
        if (asr == DOUBAO || tts == DOUBAO) {
            credential(douKey, "豆包语音 API Key 或 Access Token");
            if (!douApp.isEmpty()) credential(douApp, "豆包 App ID");
            if (tts == DOUBAO) {
                credential(resource, "豆包资源 ID");
                if (speaker.isEmpty()) throw new IllegalArgumentException("请填写豆包音色 ID。");
            }
        }
        if (speed < 60 || speed > 150 || pitch < 60 || pitch > 150)
            throw new IllegalArgumentException("语速或音调超出范围。");
    }
}
