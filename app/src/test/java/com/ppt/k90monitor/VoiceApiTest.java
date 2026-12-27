package com.ppt.k90monitor;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.InterruptedIOException;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.*;

/** All HTTP responses are intercepted in memory. No key, device or external service required. */
public class VoiceApiTest {
    private final VoiceProfile p = new VoiceProfile();
    private final AtomicReference<Request> sent = new AtomicReference<>();
    private String data = "{}";
    private int code = 200;

    private VoiceApi api() {
        p.key = "test-chat";
        p.validate();
        OkHttpClient mock = VoiceApi.HTTP.newBuilder().addInterceptor(chain -> {
            sent.set(chain.request());
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(code).message("mock").body(ResponseBody.create(MediaType.parse("application/json"), data)).build();
        }).build();
        return new VoiceApi(p, mock);
    }

    private String body() throws Exception {
        Buffer buffer = new Buffer();
        sent.get().body().writeTo(buffer);
        return buffer.readUtf8();
    }

    @Test public void compatibleChatAndHistory() throws Exception {
        p.base = "https://gateway.example/proxy/v1/";
        p.model = "my-model";
        data = "{\"choices\":[{\"message\":{\"content\":\"你好\"}}]}";
        assertEquals("你好", api().chat("提问", Collections.singletonList(new String[]{"a", "b"})));
        assertEquals("https://gateway.example/proxy/v1/chat/completions", sent.get().url().toString());
        assertEquals("Bearer test-chat", sent.get().header("Authorization"));
        JSONObject json = new JSONObject(body());
        assertEquals("my-model", json.getString("model"));
        assertEquals(4, json.getJSONArray("messages").length());
        assertFalse(body().contains("test-chat"));
    }

    @Test public void responsesAndFullPaths() throws Exception {
        p.base = "https://gateway.example/v1/responses";
        data = "{\"output\":[{\"type\":\"reasoning\"},{\"type\":\"message\",\"content\":[{\"text\":\"甲\"},{\"text\":\"乙\"}]}]}";
        assertEquals("甲乙", api().chat("问", Collections.emptyList()));
        assertEquals(p.base, sent.get().url().toString());
        assertTrue(new JSONObject(body()).has("input"));
        p.base = "https://gateway.example/v1/chat/completions/";
        assertEquals("https://gateway.example/v1/chat/completions", p.chatURL());
        assertEquals("https://gateway.example/v1", p.audioRoot());
    }

    @Test public void privateKeysDoNotCrossServices() {
        p.key = "test-chat";
        p.tts = VoiceProfile.COMPAT;
        p.audioBase = "https://voice.example/v1";
        assertThrows(IllegalArgumentException.class, p::validate);
        p.audioKey = "test-audio";
        p.validate();
        assertEquals("test-audio", p.speechKey());
        for (String url : new String[]{"http://plain.example", "https://user@host.example", "https://a.example/?key=x",
                "file:///tmp/abc", "https://host.example/#x"}) {
            p.base = url;
            assertThrows(IllegalArgumentException.class, p::validate);
        }
    }

    @Test public void noUnexpectedRequestsAfterCancellation() {
        VoiceApi v = api();
        v.cancel();
        assertThrows(InterruptedIOException.class, () -> v.chat("test", Collections.emptyList()));
        assertNull(sent.get());
    }

    @Test public void errorsDoNotLeakResponseOrCredentials() {
        code = 401;
        data = "{\"error\":\"test-chat\"}";
        VoiceApi.Failure failure = assertThrows(VoiceApi.Failure.class, () -> api().chat("test", Collections.emptyList()));
        assertFalse(failure.getMessage().contains("test-chat"));
        assertTrue(failure.getMessage().contains("401"));
        assertFalse(VoiceApi.HTTP.followRedirects());
        assertFalse(VoiceApi.HTTP.retryOnConnectionFailure());
    }

    @Test public void asrMultipart() throws Exception {
        p.asr = VoiceProfile.COMPAT;
        data = "{\"text\":\"听见了\"}";
        assertEquals("听见了", api().transcribe(new byte[]{1,2,3}));
        assertEquals("/v1/audio/transcriptions", sent.get().url().encodedPath());
        assertTrue(body().contains("question.wav"));
        assertTrue(body().contains(p.asrModel));
    }

    @Test public void doubaoAsrWithLegacyAndNewKeys() throws Exception {
        p.asr = VoiceProfile.DOUBAO;
        p.douKey = "test-dou";
        data = "{\"result\":{\"text\":\"已识别\"}}";
        assertEquals("已识别", api().transcribe(new byte[]{1,2,3}));
        assertEquals("test-dou", sent.get().header("X-Api-Key"));
        assertEquals("volc.bigasr.auc_turbo", sent.get().header("X-Api-Resource-Id"));
        assertEquals("AQID", new JSONObject(body()).getJSONObject("audio").getString("data"));
        assertNull(sent.get().header("Authorization"));
        p.douApp = "555";
        api().transcribe(new byte[]{1});
        assertEquals("555", sent.get().header("X-Api-App-Key"));
        assertEquals("test-dou", sent.get().header("X-Api-Access-Key"));
        assertNull(sent.get().header("X-Api-Key"));
    }

    @Test public void doubaoChunkedSpeech() throws Exception {
        p.tts = VoiceProfile.DOUBAO;
        p.douKey = "test-dou";
        data = "{\"code\":0,\"data\":\"AQI=\"}\n{\"code\":0,\"data\":\"Aw==\"}{\"code\":20000000}";
        assertArrayEquals(new byte[]{1,2,3}, api().speech("测试"));
        assertEquals("openspeech.bytedance.com", sent.get().url().host());
        assertEquals("test-dou", sent.get().header("X-Api-Key"));
        assertEquals("seed-tts-2.0", sent.get().header("X-Api-Resource-Id"));
        assertEquals(p.speaker, new JSONObject(body()).getJSONObject("req_params").getString("speaker"));
        assertNull(sent.get().header("Authorization"));
        p.douApp = "556";
        api().speech("测试");
        assertEquals("556", sent.get().header("X-Api-App-Id"));
        assertEquals("test-dou", sent.get().header("X-Api-Access-Key"));
        assertNull(sent.get().header("X-Api-Key"));
        assertThrows(VoiceApi.Failure.class, () -> VoiceApi.decodeDoubao("{\"code\":1234}"));
        assertThrows(VoiceApi.Failure.class, () -> VoiceApi.decodeDoubao("{\"code\":0}"));
    }

    @Test public void independentCompatibleTts() throws Exception {
        p.tts = VoiceProfile.COMPAT;
        p.audioBase = "https://voice.example/endpoint/v1";
        p.audioKey = "test-speech";
        p.voice = "my-voice";
        p.speechModel = "my-synth";
        data = "ID3";
        assertArrayEquals(new byte[]{73,68,51}, api().speech("读一下"));
        assertEquals("https://voice.example/endpoint/v1/audio/speech", sent.get().url().toString());
        assertEquals("Bearer test-speech", sent.get().header("Authorization"));
        assertEquals("my-voice", new JSONObject(body()).getString("voice"));
        assertEquals("my-synth", new JSONObject(body()).getString("model"));
    }

    @Test public void realtimeSpeechOnlySendsTheAnswer() throws Exception {
        p.tts = VoiceProfile.REALTIME;
        p.key = "not-in-body";
        JSONObject event = RealtimeSpeech.event(p, "回答");
        assertEquals("response.create", event.getString("type"));
        assertFalse(event.toString().contains(p.key));
        JSONObject response = event.getJSONObject("response");
        assertEquals(p.liveVoice, response.getJSONObject("audio").getJSONObject("output").getString("voice"));
        assertEquals("回答", response.getJSONArray("input").getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text"));
        assertEquals("audio", response.getJSONArray("output_modalities").getString(0));
    }

    @Test public void failedRecognitionIsNotAQuestion() throws Exception {
        for (String text : new String[]{"语音识别失败", " 语音识别失败，请重试！", "识别失败（5）", "Speech recognition failed.",
                "系统识别未成功（5）", "", "。。。", "\u200b"}) {
            assertThrows(VoiceApi.Failure.class, () -> api().chat(text, Collections.emptyList()));
            assertNull(sent.get());
        }
        assertTrue(VoiceInput.valid("为什么语音识别失败？"));
        assertTrue(VoiceInput.valid("语音识别失败怎么办"));
        assertEquals("", VoiceInput.best(null));
        assertEquals("今天天气", VoiceInput.best(java.util.Arrays.asList(null, "语音识别失败", " 今天天气 ")));
    }

    @Test public void rejectBadTranscriptBeforeChat() throws Exception {
        for (String result : new String[]{"{}", "{\"text\":null}", "{\"text\":false}", "{\"text\":\"语音识别失败\"}"}) {
            data = result;
            assertThrows(VoiceApi.Failure.class, () -> api().transcribe(new byte[]{1,2}));
            assertEquals("/v1/audio/transcriptions", sent.get().url().encodedPath());
        }
        p.asr = VoiceProfile.DOUBAO;
        p.douKey = "fake";
        data = "{\"result\":{\"text\":\"语音识别失败\"}}";
        assertThrows(VoiceApi.Failure.class, () -> api().transcribe(new byte[]{1}));
    }

    @Test public void storedSystemInputNeverUploadsAudio() throws Exception {
        assertEquals(VoiceProfile.COMPAT, p.asr);
        p.asr = VoiceProfile.SYSTEM;
        VoiceProfile saved = new VoiceProfile(p.json());
        assertEquals(VoiceProfile.SYSTEM, saved.asr);
        assertThrows(VoiceApi.Failure.class, () -> api().transcribe(new byte[]{1,2}));
        assertNull(sent.get());
    }

    @Test public void chunkBreaksDoNotSplitEmojiOrLoseWords() {
        String question = "甲".repeat(599) + "😀" + "乙";
        int cut = VoiceInput.chunk(question);
        // The emoji is code point 600 and occupies two UTF-16 code units.
        assertEquals(600, question.codePointCount(0, cut));
        assertTrue(question.substring(0, cut).endsWith("😀"));
        assertEquals("乙", question.substring(cut));
        assertEquals(401, VoiceInput.chunk("请".repeat(400) + "。" + "答".repeat(250)));
        assertEquals(3, VoiceInput.chunk("你好。"));
    }

    @Test public void settingsRoundTrip() throws Exception {
        p.key = "abc";
        p.tts = VoiceProfile.DOUBAO;
        p.douKey = "xyz";
        p.speed = 112;
        VoiceProfile q = new VoiceProfile(new JSONObject(p.json().toString()));
        q.validate();
        assertEquals(p.tts, q.tts);
        assertEquals(p.douKey, q.douKey);
        assertEquals(p.speed, q.speed);
    }
}
