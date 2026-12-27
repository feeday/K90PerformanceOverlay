package com.ppt.k90monitor;

/** Text entered via the keyboard. Keep manual input independent of ASR error strings. */
final class VoiceInput {
    static final int MAX_INPUT = 5000;

    static boolean valid(String text) {
        if (text == null || text.length() > MAX_INPUT) return false;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp)
                    && !Character.isISOControl(cp) && Character.getType(cp) != Character.FORMAT) return true;
            i += Character.charCount(cp);
        }
        return false;
    }

    static int chunk(String text) {
        if (text.codePointCount(0, text.length()) <= 600) return text.length();
        int split = text.offsetByCodePoints(0, 600);
        for (int i = split - 1; i > split / 2; i--)
            if ("。！？.!?\n".indexOf(text.charAt(i)) >= 0) return i + 1;
        return split;
    }
}
