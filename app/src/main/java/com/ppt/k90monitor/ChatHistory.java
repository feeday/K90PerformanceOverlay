package com.ppt.k90monitor;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Only completed user/assistant pairs can be imported or sent as context. */
final class ChatHistory {
    static final int MAX_TURNS = 100, CONTEXT_TURNS = 8;
    static final int MAX_CHARS = 120_000, CONTEXT_CHARS = 24_000;
    private static final int FILE_LIMIT = 1024 * 1024;
    private static final String FORMAT = "k90.chat.v1";

    interface Store {
        ChatHistory read() throws Exception;
        void write(ChatHistory history) throws Exception;
    }

    static final class Turn {
        final String question, answer;
        Turn(String question, String answer) { this.question = question; this.answer = answer; }
        int length() { return question.length() + answer.length(); }
    }

    private final List<Turn> turns = new ArrayList<>();
    private int characters;
    int size() { return turns.size(); }
    Turn get(int index) { return turns.get(index); }

    void add(String question, String answer) {
        if (!VoiceInput.valid(question) || answer == null || answer.trim().isEmpty()
                || answer.length() > MAX_CHARS - question.length()) throw new IllegalArgumentException();
        Turn turn = new Turn(question, answer);
        turns.add(turn);
        characters += turn.length();
        while (size() > MAX_TURNS || characters > MAX_CHARS) characters -= turns.remove(0).length();
    }

    List<String[]> recent() {
        List<String[]> result = new ArrayList<>();
        int remaining = CONTEXT_CHARS;
        for (int i = size() - 1; i >= 0 && result.size() < CONTEXT_TURNS; i--) {
            Turn turn = get(i);
            if (turn.length() > remaining) break;
            remaining -= turn.length();
            result.add(0, new String[]{turn.question, turn.answer});
        }
        return result;
    }

    String encode() throws JSONException {
        JSONArray pairs = new JSONArray();
        for (Turn turn : turns)
            pairs.put(new JSONObject().put("question", turn.question).put("answer", turn.answer));
        return new JSONObject().put("format", FORMAT).put("turns", pairs).toString();
    }

    static ChatHistory decode(String text) throws JSONException {
        JSONTokener input = new JSONTokener(text);
        Object data = input.nextValue();
        if (!(data instanceof JSONObject) || input.nextClean() != 0) throw new IllegalArgumentException();
        JSONObject root = (JSONObject) data;
        if (root.length() != 2 || !FORMAT.equals(root.opt("format"))) throw new IllegalArgumentException();
        JSONArray pairs = root.getJSONArray("turns");
        if (pairs.length() > MAX_TURNS) throw new IllegalArgumentException();
        ChatHistory history = new ChatHistory();
        for (int i = 0; i < pairs.length(); i++) {
            JSONObject pair = pairs.getJSONObject(i);
            if (pair.length() != 2 || !(pair.opt("question") instanceof String)
                    || !(pair.opt("answer") instanceof String)) throw new IllegalArgumentException();
            history.add(pair.getString("question"), pair.getString("answer"));
            if (history.size() != i + 1) throw new IllegalArgumentException();
        }
        return history;
    }

    static ChatHistory readFile(InputStream input) throws IOException, JSONException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (bytes.size() + n > FILE_LIMIT) throw new IOException("oversize");
            bytes.write(buffer, 0, n);
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        try { return decode(text); }
        catch (StackOverflowError malformed) { throw new IOException("nesting"); }
    }
}
