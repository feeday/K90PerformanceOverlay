package com.ppt.k90monitor;

import android.app.Application;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSettings;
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
import okio.Buffer;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

/** Real panel widgets with a mock chat endpoint and a simulated system TTS engine. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class FloatingVoiceTest {
    private Application app;
    private PanelChat chat;
    private EditText input;
    private Button send;
    private final VoiceProfile profile = new VoiceProfile();
    private final List<String> paths = new CopyOnWriteArrayList<>(), bodies = new CopyOnWriteArrayList<>();
    private final List<Boolean> focus = new ArrayList<>();
    private volatile String stored = "";
    private int response = 200;
    private final ChatHistory.Store memory = new ChatHistory.Store() {
        @Override public ChatHistory read() throws Exception {
            return stored.isEmpty() ? new ChatHistory() : ChatHistory.decode(stored);
        }
        @Override public void write(ChatHistory history) throws Exception { stored = history.encode(); }
    };

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        profile.base = "https://api.example/v1";
        profile.key = "test-only";
        ShadowTextToSpeech.addLanguageAvailability(Locale.SIMPLIFIED_CHINESE);
        buildPanel();
    }

    private void buildPanel() {
        OkHttpClient mock = VoiceApi.HTTP.newBuilder().addInterceptor(chain -> {
            paths.add(chain.request().url().encodedPath());
            Buffer buffer = new Buffer();
            chain.request().body().writeTo(buffer);
            bodies.add(buffer.readUtf8());
            String data = "{\"choices\":[{\"message\":{\"content\":\"模拟回答\"}}]}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(response).message("mock").body(ResponseBody.create(MediaType.parse("application/json"), data)).build();
        }).build();
        chat = new PanelChat(app, focus::add, listener -> new VoiceSession(app, profile, listener, mock, memory));
        chat.setVisibility(View.VISIBLE);
        input = (EditText) chat.getChildAt(0);
        send = (Button) chat.getChildAt(1);
    }

    private void waitFor(BooleanSupplier ready) throws Exception {
        long until = System.nanoTime() + 8_000_000_000L;
        while (!ready.getAsBoolean() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(10);
        }
        assertTrue(paths + " " + send.getText(), ready.getAsBoolean());
    }

    @After public void cleanup() { chat.reset(); }

    @Test public void panelButtonSendsOnceAndSpeaksWithoutMicOrActivity() throws Exception {
        assertEquals(2, chat.getChildCount());
        assertEquals("语音发送", send.getText().toString());
        assertTrue(input.performClick());
        assertTrue(chat.editing());
        assertTrue(input.isFocusable());
        input.setText("  现在几点  ");
        assertTrue(send.performClick());
        assertFalse(chat.editing());
        assertEquals(Arrays.asList(true, false), focus);
        assertEquals("", input.getText().toString());
        waitFor(() -> ShadowTextToSpeech.getLastTextToSpeechInstance() != null);
        TextToSpeech tts = ShadowTextToSpeech.getLastTextToSpeechInstance();
        if (shadowOf(tts).getLastSpokenText() == null) shadowOf(tts).getOnInitListener().onInit(TextToSpeech.SUCCESS);
        waitFor(() -> shadowOf(tts).getLastSpokenText() != null);
        assertEquals("模拟回答", shadowOf(tts).getLastSpokenText());
        assertEquals(Arrays.asList("/v1/chat/completions"), paths);
        assertEquals("现在几点", memory.read().get(0).question);
        assertEquals("模拟回答", memory.read().get(0).answer);
        assertNull(shadowOf(app).getNextStartedActivity());
    }

    @Test public void imeSendResumesAfterReopening() throws Exception {
        input.setText("记住蓝色");
        input.onEditorAction(EditorInfo.IME_ACTION_SEND);
        waitFor(() -> !stored.isEmpty());
        chat.reset();
        buildPanel();
        input.setText("什么颜色");
        send.performClick();
        waitFor(() -> bodies.size() == 2);
        JSONArray messages = new JSONObject(bodies.get(1)).getJSONArray("messages");
        assertEquals(4, messages.length());
        assertEquals("记住蓝色", messages.getJSONObject(1).getString("content"));
        assertEquals("模拟回答", messages.getJSONObject(2).getString("content"));
        assertEquals("什么颜色", messages.getJSONObject(3).getString("content"));
    }

    @Test public void noSendOnEmptyOrBackAndFailurePreservesDraft() throws Exception {
        input.performClick();
        input.setText("  ");
        send.performClick();
        input.setText("保留这条");
        input.onKeyPreIme(KeyEvent.KEYCODE_BACK, new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK));
        assertFalse(chat.editing());
        assertTrue(paths.isEmpty());
        response = 401;
        send.performClick();
        waitFor(() -> input.length() > 0);
        assertEquals("保留这条", input.getText().toString());
        assertEquals("语音发送", send.getText().toString());
        assertTrue(stored.isEmpty());
    }

    @Test public void cancelBeforeUiCallbackDoesNotSpeak() {
        input.setText("问题");
        send.performClick();
        assertEquals("取消请求", send.getText().toString());
        send.performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals("问题", input.getText().toString());
        assertEquals("语音发送", send.getText().toString());
        assertNull(ShadowTextToSpeech.getLastTextToSpeechInstance());
    }

    @Test public void onlyExpandedDashboardCanAcquireKeyboardFocus() {
        ShadowSettings.setCanDrawOverlays(true);
        app.getSharedPreferences(OverlayMonitorService.PREFS, Context.MODE_PRIVATE).edit()
                .putString(OverlayMonitorService.KEY_MODE, OverlayMonitorService.MODE_PANEL).apply();
        OverlayMonitorService service = Robolectric.buildService(OverlayMonitorService.class).create().get();
        try {
            PanelChat row = ReflectionHelpers.getField(service, "chat");
            WindowManager.LayoutParams window = ReflectionHelpers.getField(service, "lp");
            View overlay = ReflectionHelpers.getField(service, "overlay");
            assertEquals(View.GONE, row.getVisibility());
            ReflectionHelpers.callInstanceMethod(service, "showPanel",
                    from(PanelReader.Frame.class, new PanelReader.Frame(new MetricReader.Snapshot())),
                    from(String.class, "ROOT"), from(RedMagicBridgeReader.State.class, new RedMagicBridgeReader.State()),
                    from(NetworkDisplayReader.State.class, new NetworkDisplayReader.State()));
            assertSame(overlay, row.getParent());
            assertEquals(View.VISIBLE, row.getVisibility());
            assertTrue((window.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
            row.getChildAt(0).performClick();
            assertEquals(0, window.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
            assertTrue((window.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0);
            row.finishEditing();
            assertTrue((window.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
            overlay.performClick();
            assertEquals(View.GONE, row.getVisibility());
            overlay.performClick();
            assertEquals(View.VISIBLE, row.getVisibility());
            ReflectionHelpers.callInstanceMethod(service, "leavePanel");
            assertEquals(View.GONE, row.getVisibility());
        } finally { service.onDestroy(); }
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
