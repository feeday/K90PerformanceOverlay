package com.ppt.k90monitor;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Some recognition services return their error message as a successful hypothesis. */
final class VoiceInput {
    private static final Pattern MARKS = Pattern.compile("[\\p{P}\\s\\p{Z}\\p{Cf}]+");
    private static final Pattern ERROR = Pattern.compile(
            "(?:系统)?(?:语音|语音输入)?识别(?:失败|出错|未成功|错误)(?:错误码)?[0-9]{0,3}(?:请重试|请再试一次|请重新说话)?"
            + "|(?:未|没有)识别到(?:有效)?(?:语音|文字)|未检测到语音|speechrecognitionfailed|recognitionfailed|nomatch|null");

    static boolean valid(String text) {
        if (text == null || text.length() > 5000) return false;
        String normalized = MARKS.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
        return !normalized.isEmpty() && !ERROR.matcher(normalized).matches();
    }

    static String best(List<String> alternatives) {
        if (alternatives != null) for (String value : alternatives) if (valid(value)) return value.trim();
        return "";
    }

    static int chunk(String text) {
        if (text.codePointCount(0, text.length()) <= 600) return text.length();
        int split = text.offsetByCodePoints(0, 600);
        for (int i = split - 1; i > split / 2; i--)
            if ("。！？.!?\n".indexOf(text.charAt(i)) >= 0) return i + 1;
        return split;
    }
}
