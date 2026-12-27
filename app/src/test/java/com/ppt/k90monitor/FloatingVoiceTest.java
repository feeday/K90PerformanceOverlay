package com.ppt.k90monitor;

import android.Manifest;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.os.Looper;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.View;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAudioRecord;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.shadows.ShadowSpeechRecognizer;
import org.robolectric.shadows.ShadowTextToSpeech;
import org.robolectric.util.ReflectionHelpers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** Android framework shadows, synthetic audio and in-memory HTTP. No external keys or recordings. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class FloatingVoiceTest {
    private Application app;
    private VoiceSession session;
    private MicOverlayService service;
    private final VoiceProfile profile = new VoiceProfile();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final List<VoiceSession.State> states = new ArrayList<>();
    private String last = "";

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        profile.base = "https://api.example/v1";
        profile.key = "test-only";
        ShadowTextToSpeech.addLanguageAvailability(Locale.SIMPLIFIED_CHINESE);
    }

    private VoiceSession build(Context context) {
        OkHttpClient mock = VoiceApi.HTTP.newBuilder().addInterceptor(chain -> {
            String path = chain.request().url().encodedPath();
            paths.add(path);
            String data = path.endsWith("transcriptions") ? "{\"text\":\"现在几点\"}"
                    : "{\"choices\":[{\"message\":{\"content\":\"模拟回答\"}}]}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("mock").body(ResponseBody.create(MediaType.parse("application/json"), data)).build();
        }).build();
        return new VoiceSession(context, profile, (state, message) -> {
            states.add(state);
            last = message;
        }, mock);
    }

    private void waitFor(BooleanSupplier ready) throws Exception {
        long until = System.nanoTime() + 8_000_000_000L;
        while (!ready.getAsBoolean() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue(states + " " + paths + " " + last, ready.getAsBoolean());
    }

    @After public void cleanup() {
        if (service != null) service.onDestroy();
        else if (session != null) session.close();
    }

    @Test public void oneFloatingTapRecordsThenSpeaksWithNoActivity() throws Exception {
        ShadowSettings.setCanDrawOverlays(true);
        ShadowAudioRecord.setSourceProvider(recorder -> new ShadowAudioRecord.AudioRecordSource() {
            int frames;
            @Override public int readInShortArray(short[] out, int offset, int size, boolean blocking) {
                Arrays.fill(out, offset, offset + size, (short) (frames++ < 30 ? 3600 : 0));
                return size;
            }
        });
        service = Robolectric.buildService(MicOverlayService.class).create().get();
        // Inject a profile instead of a device-bound KeyStore entry.
        session = build(service);
        ReflectionHelpers.setField(service, "session", session);
        View button = ReflectionHelpers.getField(service, "button");
        assertTrue(MicOverlayService.running);
        assertTrue(states.isEmpty());
        assertTrue(button.performClick());
        assertEquals(VoiceSession.State.LISTENING, states.get(0));
        waitFor(() -> states.contains(VoiceSession.State.SPEAKING) || states.contains(VoiceSession.State.ERROR));
        assertTrue(last, states.contains(VoiceSession.State.SPEAKING));
        assertEquals(Arrays.asList("/v1/audio/transcriptions", "/v1/chat/completions"), paths);
        TextToSpeech tts = ShadowTextToSpeech.getLastTextToSpeechInstance();
        assertNotNull(tts);
        if (shadowOf(tts).getLastSpokenText() == null) shadowOf(tts).getOnInitListener().onInit(TextToSpeech.SUCCESS);
        waitFor(() -> shadowOf(tts).getLastSpokenText() != null);
        assertEquals("模拟回答", shadowOf(tts).getLastSpokenText());
        assertNull(shadowOf(app).getNextStartedActivity());
        assertEquals(1, java.util.Collections.frequency(states, VoiceSession.State.LISTENING));
    }

    private SpeechRecognizer beginSystemRecognition() {
        profile.asr = VoiceProfile.SYSTEM;
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false);
        android.content.pm.ResolveInfo info = new android.content.pm.ResolveInfo();
        info.serviceInfo = new android.content.pm.ServiceInfo();
        info.serviceInfo.applicationInfo = new ApplicationInfo();
        info.serviceInfo.packageName = info.serviceInfo.applicationInfo.packageName = "example.speech";
        info.serviceInfo.name = "example.speech.Recognition";
        shadowOf(app.getPackageManager()).addResolveInfoForIntent(new Intent(RecognitionService.SERVICE_INTERFACE), info);
        session = build(app);
        session.tap();
        shadowOf(Looper.getMainLooper()).idle();
        SpeechRecognizer recognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer();
        assertNotNull(last, recognizer);
        return recognizer;
    }

    @Test public void errorTextAsRecognitionResultNeverReachesChat() {
        SpeechRecognizer recognizer = beginSystemRecognition();
        Bundle result = new Bundle();
        result.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,
                new ArrayList<>(Arrays.asList("语音识别失败")));
        shadowOf(recognizer).triggerOnResults(result);
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(VoiceSession.State.ERROR, states.get(states.size() - 1));
        assertTrue(paths.isEmpty());
        assertTrue(shadowOf(recognizer).isDestroyed());
    }

    @Test public void systemErrorDoesNotStartAnActivityOrSendAQuestion() {
        SpeechRecognizer recognizer = beginSystemRecognition();
        shadowOf(recognizer).triggerOnError(SpeechRecognizer.ERROR_CLIENT);
        assertTrue(last, last.contains("5"));
        assertTrue(shadowOf(recognizer).isDestroyed());
        assertTrue(paths.isEmpty());
        assertNull(shadowOf(app).getNextStartedActivity());
    }

    @Test public void noPermissionNoRecordingOrActivity() {
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        session = build(app);
        session.tap();
        assertEquals(Arrays.asList(VoiceSession.State.ERROR), states);
        assertTrue(paths.isEmpty());
        assertNull(shadowOf(app).getNextStartedActivity());
    }

    @Test public void silentMicDoesNotProduceARequest() throws Exception {
        session = build(app);
        session.tap();
        waitFor(() -> states.contains(VoiceSession.State.ERROR));
        assertTrue(last, last.contains("未检测到"));
        assertTrue(paths.isEmpty());
    }

    @Test public void cancelBeforeCallbackCannotPlayOrContinue() {
        session = build(app);
        session.tap();
        session.tap();
        session.tap();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(Arrays.asList(VoiceSession.State.LISTENING, VoiceSession.State.WAITING, VoiceSession.State.IDLE), states);
        assertTrue(paths.isEmpty());
    }

    @Test public void catalogMergesDuplicateEntriesAndRetainsSplits() {
        PackageInfo p = new PackageInfo();
        p.packageName = "example.split";
        p.versionName = "12";
        p.applicationInfo = new ApplicationInfo();
        p.applicationInfo.packageName = p.packageName;
        p.applicationInfo.sourceDir = "/data/app/example.split/base.apk";
        p.applicationInfo.splitSourceDirs = new String[]{"/data/app/example.split/config.zh.apk"};
        shadowOf(app.getPackageManager()).installPackage(p);
        AppCatalog catalog = new AppCatalog(app.getPackageManager());
        AppCatalog.Result result = catalog.scan();
        assertTrue(result.entries.containsKey(p.packageName));
        assertEquals(1, result.sorted().stream().filter(a -> a.pkg.equals(p.packageName)).count());
        assertEquals(2, catalog.lookup(p.packageName).parts.length);
        assertNull(catalog.lookup("example.not.installed"));
    }
}
