package com.ppt.k90monitor;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** No Android runtime, network, device credentials or recorded audio needed. */
public class BackupSpeechTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    static Map<String, byte[]> zip(byte[] archive) throws Exception {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(archive))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) files.put(e.getName(), z.readAllBytes());
        }
        return files;
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("apk_export"), a = dir.resolve("base.apk"), b = dir.resolve("split_config.en.apk");
        try {
            byte[] apk = args.length == 1 ? Files.readAllBytes(Path.of(args[0])) : new byte[150000];
            byte[] part = { 0, 1, 2, 3 };
            Files.write(a, apk);
            Files.write(b, part);
            ApkArchive.App single = new ApkArchive.App("One", "pkg.a", "7.0", a.toString(), null, false);
            ApkArchive.App split = new ApkArchive.App("Two", "pkg.b", "1/2", a.toString(), new String[]{b.toString()}, false);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            long[] bytes = {0};
            ApkArchive.Progress count = (i, n) -> bytes[0] += n;
            check(ApkArchive.fileName(Arrays.asList(single)).equals("pkg.a-7.0.apk"));
            ApkArchive.write(Arrays.asList(single), out, count);
            check(Arrays.equals(apk, out.toByteArray()) && bytes[0] == apk.length);
            out.reset();
            check(ApkArchive.fileName(Arrays.asList(split)).equals("pkg.b-1_2.apks"));
            ApkArchive.write(Arrays.asList(split), out, count);
            Map<String, byte[]> entries = zip(out.toByteArray());
            check(entries.size() == 2 && Arrays.equals(apk, entries.get("base.apk")));
            check(Arrays.equals(part, entries.get("split_config.en.apk")));
            out.reset();
            ApkArchive.write(Arrays.asList(single, split), out, count);
            entries = zip(out.toByteArray());
            check(entries.size() == 3 && Arrays.equals(apk, entries.get("pkg.a-7.0/base.apk")));
            check(Arrays.equals(part, entries.get("pkg.b-1_2/split_config.en.apk")));
            try {
                ApkArchive.write(Arrays.asList(single), out, (i,n) -> { throw new InterruptedIOException(); });
                throw new AssertionError("not cancelled");
            } catch (InterruptedIOException expected) { }
        } finally {
            Files.deleteIfExists(a); Files.deleteIfExists(b); Files.deleteIfExists(dir);
        }

        SpeechAudio detector = new SpeechAudio();
        short[] quiet = new short[320], speech = new short[320];
        Arrays.fill(speech, (short) 4200);
        for (int i = 0; i < 20; i++) check(!detector.feed(speech,320));
        check(detector.heard());
        for (int i = 0; i < 64; i++) check(!detector.feed(quiet,320));
        check(detector.feed(quiet,320));
        detector = new SpeechAudio();
        for (int i = 0; i < 499; i++) check(!detector.feed(quiet,320));
        check(detector.feed(quiet,320) && !detector.heard());
        detector = new SpeechAudio();
        for (int i = 0; i < 2249; i++) check(!detector.feed(speech,320));
        check(detector.feed(speech,320));
        byte[] wav = SpeechAudio.wav(new byte[32000], 16000);
        ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        check(wav.length == 32044 && header.getInt(4) == 32036 && header.getInt(24) == 16000
                && header.getInt(28) == 32000 && header.getShort(34) == 16 && header.getInt(40) == 32000);
        System.out.println("PASS: single APK exact bytes, APKS, grouped ZIP, cancellation, WAV, silence and speech limits");
    }
}
