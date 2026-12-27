package com.ppt.k90monitor;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Each turn has its own cancellation handle. No automatic retries, cookies or redirects. */
final class VoiceApi {
    static final class Failure extends IOException {
        Failure(String message) { super(message); }
    }
    static final int AUDIO_LIMIT = 12 * 1024 * 1024;
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    static final OkHttpClient HTTP = new OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS).callTimeout(80, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build();
    private static final String DOU = "https://openspeech.bytedance.com/api/v3/";
    private final VoiceProfile p;
    private final OkHttpClient client;
    private volatile Call active;
    private volatile boolean cancelled;
    private volatile RealtimeSpeech live;

    VoiceApi(VoiceProfile p) { this(p, HTTP); }
    VoiceApi(VoiceProfile p, OkHttpClient client) { this.p = p; this.client = client; }

    void cancel() {
        cancelled = true;
        Call call = active;
        if (call != null) call.cancel();
        RealtimeSpeech speech = live;
        if (speech != null) speech.cancel();
    }

    private void check() throws InterruptedIOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    private Request.Builder bearer(String url, String token) {
        return new Request.Builder().url(url).header("Authorization", "Bearer " + token);
    }

    private Request.Builder doubao(boolean input) {
        Request.Builder req = new Request.Builder().url(DOU + (input ? "auc/bigmodel/recognize/flash" : "tts/unidirectional"))
                .header("X-Api-Resource-Id", input ? "volc.bigasr.auc_turbo" : p.resource)
                .header("X-Api-Request-Id", UUID.randomUUID().toString());
        if (input) req.header("X-Api-Sequence", "-1");
        if (p.douApp.isEmpty()) req.header("X-Api-Key", p.douKey);
        else req.header(input ? "X-Api-App-Key" : "X-Api-App-Id", p.douApp)
                .header("X-Api-Access-Key", p.douKey);
        return req;
    }

    private byte[] post(Request.Builder request, RequestBody body, int max, String task) throws Exception {
        check();
        Call call = client.newCall(request.post(body).build());
        active = call;
        try {
            check();
            try (Response r = call.execute()) {
                if (!r.isSuccessful()) {
                    int code = r.code();
                    String hint = code == 401 || code == 403 ? "请检查密钥与服务授权"
                            : code == 429 ? "额度不足或请求过快"
                            : (code == 404 || code == 405) && "语音转写".equals(task)
                                ? "此地址或模型不支持转写，请检查 /audio/transcriptions 或单独配置语音地址"
                            : code >= 300 && code < 400 ? "已阻止重定向，请填写最终地址"
                            : "请检查接口、模型及服务开通状态";
                    throw new Failure(task + "失败（HTTP " + code + "），" + hint);
                }
                String status = r.header("X-Api-Status-Code");
                if (status != null && !"20000000".equals(status) && !"0".equals(status))
                    throw new Failure(task + "失败，请检查豆包授权与资源 ID。"
                            + (status.matches("[0-9]{1,12}") ? "错误码 " + status : ""));
                if (r.body() == null) throw new Failure(task + "没有返回数据");
                try (InputStream in = r.body().byteStream()) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        check();
                        if (bytes.size() + n > max) throw new Failure(task + "返回内容过大，请缩短问题。");
                        bytes.write(buffer, 0, n);
                    }
                    return bytes.toByteArray();
                }
            }
        } finally { active = null; }
    }

    private static RequestBody json(JSONObject o) { return RequestBody.create(JSON, o.toString()); }
    private static String utf8(byte[] body) { return new String(body, StandardCharsets.UTF_8); }
    private static JSONObject message(String role, String text) throws Exception {
        return new JSONObject().put("role", role).put("content", text);
    }

    String transcribe(byte[] wav) throws Exception {
        if (p.asr != VoiceProfile.COMPAT && p.asr != VoiceProfile.DOUBAO)
            throw new Failure("当前未开启云端语音转写。");
        boolean dou = p.asr == VoiceProfile.DOUBAO;
        Request.Builder req;
        RequestBody body;
        if (dou) {
            req = doubao(true);
            body = json(new JSONObject().put("user", new JSONObject().put("uid", "k90"))
                    .put("audio", new JSONObject().put("data", Base64.getEncoder().encodeToString(wav)))
                    .put("request", new JSONObject().put("model_name", "bigmodel").put("enable_punc", true)));
        } else {
            req = bearer(p.audioRoot() + "/audio/transcriptions", p.speechKey());
            body = new MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("model", p.asrModel)
                    .addFormDataPart("file", "question.wav", RequestBody.create(MediaType.parse("audio/wav"), wav))
                    .build();
        }
        JSONObject result = new JSONObject(utf8(post(req, body, 1 << 20, dou ? "豆包识别" : "语音转写")));
        if (dou) result = result.optJSONObject("result");
        Object value = result == null ? null : result.opt("text");
        String text = value instanceof String ? (String) value : null;
        if (!VoiceInput.valid(text)) throw new Failure("未识别到有效语音，请重试或换用其他转写服务。");
        return text.trim();
    }

    String chat(String question, List<String[]> history) throws Exception {
        if (!VoiceInput.valid(question)) throw new Failure("未听清问题，请重新说话。");
        String url = p.chatURL();
        boolean responses = url.endsWith("/responses");
        JSONArray messages = new JSONArray();
        if (!p.prompt.isEmpty()) messages.put(message("system", p.prompt));
        for (String[] turn : history) {
            messages.put(message("user", turn[0]));
            messages.put(message("assistant", turn[1]));
        }
        messages.put(message("user", question));
        JSONObject body = new JSONObject().put("model", p.model).put(responses ? "input" : "messages", messages)
                .put("stream", false);
        if (responses || VoiceProfile.root(p.base).equals(VoiceProfile.OFFICIAL)) body.put("store", false);
        byte[] data = post(bearer(url, p.key), json(body), 2 << 20, "对话");
        return answer(new JSONObject(utf8(data)));
    }

    static String answer(JSONObject response) throws Failure {
        StringBuilder out = new StringBuilder();
        JSONArray choices = response.optJSONArray("choices");
        if (choices != null && choices.optJSONObject(0) != null) {
            JSONObject message = choices.optJSONObject(0).optJSONObject("message");
            if (message != null) {
                Object content = message.opt("content");
                if (content instanceof String) out.append(content);
                if (content instanceof JSONArray) appendParts(out, (JSONArray) content);
                if (out.length() == 0 && !message.isNull("refusal")) out.append(message.optString("refusal"));
            }
        }
        JSONArray items = response.optJSONArray("output");
        if (out.length() == 0 && items != null) {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item != null && "message".equals(item.optString("type"))) appendParts(out, item.optJSONArray("content"));
            }
        }
        if (out.length() == 0 && !response.isNull("output_text")) out.append(response.optString("output_text"));
        String text = out.toString().trim();
        if (text.isEmpty()) throw new Failure("对话接口没有返回可读文字，请检查模型或兼容协议。");
        return text;
    }

    private static void appendParts(StringBuilder out, JSONArray content) {
        if (content == null) return;
        for (int i = 0; i < content.length(); i++) {
            JSONObject part = content.optJSONObject(i);
            if (part != null && !part.isNull("text")) out.append(part.optString("text"));
        }
    }

    byte[] speech(String text) throws Exception {
        check();
        if (p.tts == VoiceProfile.REALTIME) {
            RealtimeSpeech session = new RealtimeSpeech();
            live = session;
            check();
            return session.synthesize(client, p, text);
        }
        if (p.tts == VoiceProfile.DOUBAO) {
            JSONObject audio = new JSONObject().put("format", "mp3").put("sample_rate", 24000)
                    .put("speech_rate", p.speed - 100);
            JSONObject params = new JSONObject().put("text", text).put("speaker", p.speaker).put("audio_params", audio);
            JSONObject body = new JSONObject().put("user", new JSONObject().put("uid", "k90")).put("req_params", params);
            return decodeDoubao(utf8(post(doubao(false), json(body), 18 << 20, "豆包合成")));
        }
        JSONObject body = new JSONObject().put("input", text).put("model", p.speechModel)
                .put("voice", p.voice).put("speed", p.speed / 100d).put("response_format", "mp3");
        byte[] data = post(bearer(p.audioRoot() + "/audio/speech", p.speechKey()), json(body), AUDIO_LIMIT, "语音合成");
        if (data.length == 0 || data[0] == '{') throw new Failure("语音接口未返回音频，请核对语音模型和音色。");
        return data;
    }

    static byte[] decodeDoubao(String jsonStream) throws Exception {
        // The HTTP transport may join or split JSON objects at arbitrary byte boundaries.
        JSONTokener tokens = new JSONTokener(jsonStream);
        ByteArrayOutputStream audio = new ByteArrayOutputStream();
        while (tokens.nextClean() != 0) {
            tokens.back();
            Object item = tokens.nextValue();
            if (!(item instanceof JSONObject)) throw new Failure("豆包语音返回格式异常。");
            JSONObject chunk = (JSONObject) item;
            int code = chunk.optInt("code", -1);
            if (code == 20000000) break;
            if (code != 0) throw new Failure("豆包合成失败（" + code + "），请检查资源和音色。");
            if (chunk.isNull("data") || chunk.optString("data").isEmpty()) continue;
            byte[] part = Base64.getDecoder().decode(chunk.getString("data"));
            if (audio.size() + part.length > AUDIO_LIMIT) throw new Failure("合成音频过长。");
            audio.write(part);
        }
        if (audio.size() == 0) throw new Failure("豆包未返回音频，请检查语音服务与音色授权。");
        return audio.toByteArray();
    }
}
