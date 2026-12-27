package com.ppt.k90monitor;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

public class ChatHistoryTest {
    @Test public void boundedHistorySurvivesJsonRoundTrip() throws Exception {
        ChatHistory chats = new ChatHistory();
        for (int i = 1; i <= 112; i++) chats.add("问" + i, "答" + i + "\n😀");
        String json = chats.encode();
        ChatHistory loaded = ChatHistory.readFile(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
        assertEquals(100, loaded.size());
        assertEquals("问13", loaded.get(0).question);
        assertEquals("答112\n😀", loaded.get(99).answer);
        List<String[]> recent = loaded.recent();
        assertEquals(8, recent.size());
        assertEquals("问105", recent.get(0)[0]);
        assertEquals("问112", recent.get(7)[0]);
        assertEquals(2, new JSONObject(json).length());
        assertFalse(json.contains("key"));
        assertFalse(json.contains("prompt"));
    }

    @Test public void limitsDropWholePairsOnly() throws Exception {
        ChatHistory chats = new ChatHistory();
        for (int i = 0; i < 13; i++) chats.add("问" + i, "答".repeat(10000));
        assertEquals(11, chats.size());
        assertEquals(2, chats.recent().size());
        assertEquals("问11", chats.recent().get(0)[0]);
        assertThrows(IllegalArgumentException.class, () -> chats.add("大", "a".repeat(ChatHistory.MAX_CHARS)));
        assertEquals(11, chats.size());
    }

    @Test public void rejectUntrustedBackupShapesAndSizes() {
        for (String bad : new String[]{
                "broken", "{}", "{\"format\":\"k90.chat.v1\",\"turns\":[]} trailing",
                "{\"format\":\"k90.chat.v1\",\"turns\":[{\"question\":\"q\",\"answer\":true}]}",
                "{\"format\":\"k90.chat.v1\",\"turns\":[{\"question\":\"q\",\"answer\":\"a\",\"role\":\"system\"}]}",
                "{\"format\":\"k90.chat.v1\",\"turns\":[],\"key\":\"x\"}"})
            assertThrows(Exception.class, () -> ChatHistory.decode(bad));
        assertThrows(Exception.class, () -> ChatHistory.readFile(new ByteArrayInputStream(new byte[1048577])));
    }

    @Test public void accountAndEndpointAreIsolated() throws Exception {
        VoiceProfile p = new VoiceProfile();
        p.key = "private-chat-key";
        String scope = VoiceStore.scope(p);
        assertFalse(scope.contains(p.key));
        p.tts = VoiceProfile.REALTIME;
        p.model = "another";
        assertEquals(scope, VoiceStore.scope(p));
        p.base = "https://other.example/v1";
        assertNotEquals(scope, VoiceStore.scope(p));
        p.base = VoiceProfile.OFFICIAL;
        p.key = "different-chat-key";
        assertNotEquals(scope, VoiceStore.scope(p));
    }
}
