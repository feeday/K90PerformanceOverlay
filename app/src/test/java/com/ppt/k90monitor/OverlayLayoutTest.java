package com.ppt.k90monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Looper;
import android.view.View;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowSettings;
import org.robolectric.util.ReflectionHelpers;

import java.util.EnumMap;
import java.util.EnumSet;

import static com.ppt.k90monitor.DisplayItem.*;
import static com.ppt.k90monitor.OverlayMonitorService.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import static org.robolectric.util.ReflectionHelpers.ClassParameter.from;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, application = Application.class)
public class OverlayLayoutTest {
    private Application app;
    private SharedPreferences prefs;

    @Before public void setup() {
        app = RuntimeEnvironment.getApplication();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().clear().apply();
    }

    private static CpuDiagnostics.Reading cpuScan() {
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(new CpuDiagnostics.Zone("thermal_zone5", "cpu-0-0-0", "37600", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("thermal_zone6", "cpu-0-0-1", "39100", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("thermal_zone7", "cpu-0-1-0", "40300", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("thermal_zone70", "cpu-hw-trip-0", "95000", "APP"));
        return hw;
    }

    @Test public void comparisonRowFollowsCpuVisibilityAndSharesTheDisplayedReading() {
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.addHardware(cpuScan(), CpuTemperature.MIDDLE);
        PanelReader.Frame frame = new PanelReader.Frame(s);
        PanelView panel = new PanelView(app);
        EnumSet<DisplayItem> items = defaults(MODE_PANEL);
        NetworkDisplayReader.State net = new NetworkDisplayReader.State();
        panel.update(frame, null, net, "APP", false, 100, 232, 1200, items);
        String info = panel.getContentDescription().toString();
        assertTrue(info.contains("CPU 温度 39.1°C"));
        assertTrue(info.contains("HOT 40.3°C"));
        assertTrue(info.contains("SRC TZ6 cpu-0-0-1"));
        assertEquals(17, new PanelLayout(items, false, 8, false, true).coreTop
                - new PanelLayout(items, false, 8, false).coreTop);
        panel.update(frame, null, net, "APP", true, 100, 232, 1200, items);
        assertFalse(panel.getContentDescription().toString().contains("HOT"));
        items.remove(CPU_TEMP);
        panel.update(frame, null, net, "APP", false, 100, 232, 1200, items);
        assertFalse(panel.getContentDescription().toString().contains("SRC"));
        s.addHardware(cpuScan(), CpuTemperature.HOT);
        panel.update(frame, null, net, "APP", false, 100, 232, 1200, defaults(MODE_PANEL));
        assertTrue(panel.getContentDescription().toString().contains("CPU 温度 40.3°C"));
        assertFalse(panel.getContentDescription().toString().contains("HOT"));
    }

    @Test public void pickerOnlySavesAppliedProbeAndSkipsTripNodes() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        try {
            for (int action : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE}) {
                CpuTemperatureDialog options = new CpuTemperatureDialog(activity, prefs, () -> {});
                lastTemperatures = new CpuTemperature(cpuScan(), CpuTemperature.MIDDLE);
                options.show();
                AlertDialog dialog = ReflectionHelpers.getField(options, "dialog");
                android.widget.RadioGroup choices = ReflectionHelpers.getField(options, "choices");
                assertNull(choices.findViewWithTag("cpu-hw-trip-0"));
                choices.findViewWithTag("cpu-0-0-0").performClick();
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
                assertEquals(choices.findViewWithTag("cpu-0-0-0").getId(), choices.getCheckedRadioButtonId());
                dialog.getButton(action).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                if (action == AlertDialog.BUTTON_NEGATIVE) assertFalse(prefs.contains(CpuTemperature.KEY));
                else assertEquals("cpu-0-0-0", temperatureMode(prefs));
            }
        } finally {
            lastTemperatures = null;
            activity.finish();
        }
    }

    @Test public void powerDirectionUsesBatteryStatusEvenOnInvertedMeters() {
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.volts = 4;
        for (int sign : new int[]{1, -1}) {
            s.microamps = sign * 1250000L;
            s.flow = MetricReader.batteryFlow(BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_PLUGGED_USB);
            assertEquals("+5.00 W", PanelView.watts(s));
            s.flow = MetricReader.batteryFlow(BatteryManager.BATTERY_STATUS_DISCHARGING, 1);
            assertEquals("-5.00 W", PanelView.watts(s));
            s.flow = MetricReader.batteryFlow(BatteryManager.BATTERY_STATUS_CHARGING, 0);
            assertEquals("-5.00 W", PanelView.watts(s));
            for (int state : new int[]{BatteryManager.BATTERY_STATUS_FULL, BatteryManager.BATTERY_STATUS_NOT_CHARGING,
                    BatteryManager.BATTERY_STATUS_UNKNOWN}) {
                s.flow = MetricReader.batteryFlow(state, BatteryManager.BATTERY_PLUGGED_AC);
                assertEquals("—", PanelView.watts(s));
            }
        }
        s.microamps = 0;
        assertEquals("0.00 W", PanelView.watts(s));
    }

    @Test public void androidCutoutKeepsTheRealLensCenterAndRejectsUnusableBounds() {
        android.graphics.Rect inset = new android.graphics.Rect(0, 90, 0, 0);
        android.view.DisplayCutout cutout = new android.view.DisplayCutout(inset,
                java.util.Collections.singletonList(new android.graphics.Rect(440, 0, 502, 90)));
        CutoutLayout layout = CameraDock.fromCutout(943, 2048, 2.4f, cutout);
        assertNotNull(layout);
        assertEquals(471, layout.lensX);
        assertEquals(59, layout.lensY);
        assertNull(CameraDock.fromCutout(943, 2048, 2.4f, null));
        assertNull(CameraDock.fromCutout(943, 2048, 2.4f, new android.view.DisplayCutout(inset,
                java.util.Collections.singletonList(new android.graphics.Rect(270, 0, 673, 90)))));
    }

    @Test public void legacyChoicesSelectOneSensorAndResetRestoresPower() {
        DisplayItem.save(prefs, MODE_TEMP, EnumSet.of(CLOCK, CPU_TEMP, GPU_TEMP, BAT_TEMP, DDR, UP));
        assertEquals(EnumSet.of(CLOCK, CPU_TEMP, UP), DisplayItem.read(prefs, MODE_TEMP));
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        DisplayOptions options = new DisplayOptions(activity, prefs, MODE_TEMP);
        options.show();
        AlertDialog dialog = ReflectionHelpers.getField(options, "dialog");
        android.widget.RadioGroup sources = ReflectionHelpers.getField(options, "sources");
        sources.findViewWithTag(BAT_TEMP).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(EnumSet.of(CLOCK, BAT_TEMP, UP), DisplayItem.read(prefs, MODE_TEMP));
        options = new DisplayOptions(activity, prefs, MODE_TEMP);
        options.show();
        dialog = ReflectionHelpers.getField(options, "dialog");
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(EnumSet.of(CLOCK, CPU_TEMP, POWER, DOWN, UP, COOLER), DisplayItem.read(prefs, MODE_TEMP));
        activity.finish();
    }

    @Test public void smallExpandedWindowUsesOneRowWithAnInPlaceAction() {
        PanelChat row = new PanelChat(app, focus -> {});
        row.setVisibility(View.VISIBLE);
        EditText input = (EditText) row.getChildAt(0);
        Button send = (Button) row.getChildAt(1);
        input.setText("跨尺寸保留的草稿");
        float density = app.getResources().getDisplayMetrics().density;
        for (int zoom : new int[]{70, 80, 90, 100, 115, 130, 70}) {
            int width = Math.round(density * PanelView.WIDTH) * zoom / 100;
            row.fit(false, width);
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED);
            row.layout(0, 0, width, row.getMeasuredHeight());
            assertTrue(input.getWidth() >= width * .6);
            assertTrue(send.getWidth() > 0);
            assertEquals(width - Math.round(width * (float) PanelView.EDGE / PanelView.WIDTH), send.getRight());
            assertEquals(0, send.getScrollX());
            assertEquals(input.getHeight(), send.getHeight());
            assertEquals("跨尺寸保留的草稿", input.getText().toString());
            if (zoom <= 80) {
                assertEquals(input.getRight(), send.getLeft());
                assertEquals("语音发送", send.getContentDescription());
                assertTrue(row.getHeight() <= 30 * density);
            } else assertEquals("语音发送", send.getText().toString());
        }
        row.reset();
    }

    @Test public void panelReflowsAsRowsAndDialsAreRemoved() {
        EnumSet<DisplayItem> items = defaults(MODE_PANEL);
        PanelLayout normal = new PanelLayout(items, false, 8, false);
        assertTrue(normal.side);
        assertEquals(4, normal.dials.size());
        assertEquals(96, new PanelLayout(items, true, 8, true).height);
        items.remove(CORES);
        PanelLayout shortList = new PanelLayout(items, false, 8, false);
        assertFalse(shortList.side);
        assertEquals(0, shortList.coreHeight);
        assertTrue(shortList.height < normal.height);
        items.removeAll(normal.dials);
        PanelLayout textOnly = new PanelLayout(items, false, 8, false);
        assertEquals(PanelLayout.RING_ROW, shortList.height - textOnly.height);
        assertFalse(textOnly.side);
        assertEquals(20, new PanelLayout(items, false, 8, true).height - textOnly.height);
        assertEquals(30, new PanelLayout(EnumSet.of(CHAT), false, 8, false).height);
    }

    @Test public void dialogCancelResetAndApplyAreScopedToOneMode() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        DisplayItem.save(prefs, MODE_TEMP, EnumSet.of(DOWN));
        DisplayItem.save(prefs, MODE_PANEL, EnumSet.of(CPU, CHAT));
        DisplayOptions options = new DisplayOptions(activity, prefs, MODE_PANEL);
        options.show();
        AlertDialog dialog = ReflectionHelpers.getField(options, "dialog");
        EnumMap<DisplayItem, CheckBox> checks = ReflectionHelpers.getField(options, "checks");
        View example = ReflectionHelpers.getField(options, "preview");
        example.performClick();
        checks.get(CPU).setChecked(false);
        checks.get(CHAT).setChecked(false);
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        assertTrue(checks.get(CORES).isChecked());
        assertTrue(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        dialog.cancel();
        assertEquals(EnumSet.of(CPU, CHAT), DisplayItem.read(prefs, MODE_PANEL));
        options = new DisplayOptions(activity, prefs, MODE_PANEL);
        options.show();
        dialog = ReflectionHelpers.getField(options, "dialog");
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertEquals(defaults(MODE_PANEL), DisplayItem.read(prefs, MODE_PANEL));
        assertEquals(EnumSet.of(DOWN), DisplayItem.read(prefs, MODE_TEMP));
        assertEquals(defaults(MODE_FULL), DisplayItem.read(prefs, MODE_FULL));
        activity.finish();
    }

    private static void touch(PanelView panel, int type, float x, float y) {
        MotionEvent event = MotionEvent.obtain(0, 50, type, x, y, 0);
        try { assertTrue(panel.onTouchEvent(event)); }
        finally { event.recycle(); }
    }

    @Test public void cpuTableSwitchesAndScrollsWithoutGrowingWindow() {
        PanelView panel = new PanelView(app);
        PanelReader.Frame frame = new PanelReader.Frame(new MetricReader.Snapshot());
        panel.update(frame, null, new NetworkDisplayReader.State(), "APP", false, 100, 230, 1000, EnumSet.of(CORES));
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int height = panel.getMeasuredHeight(), width = panel.getMeasuredWidth();
        float scale = ReflectionHelpers.getField(panel, "scale");
        PanelLayout layout = ReflectionHelpers.getField(panel, "layout");
        float x = 80 * scale, head = (layout.coreTop + 8) * scale;
        touch(panel, MotionEvent.ACTION_DOWN, x, head);
        touch(panel, MotionEvent.ACTION_UP, x, head);
        assertTrue(panel.showingProcesses());
        java.util.List<PanelProcesses.Row> rows = new java.util.ArrayList<>();
        for (int i = 0; i < 20; i++) rows.add(new PanelProcesses.Row(i + 1, "process" + i, 20 - i));
        panel.setProcesses(new PanelProcesses.Snapshot(rows, false, 0));
        float y = (layout.coreTop + 35) * scale;
        touch(panel, MotionEvent.ACTION_DOWN, x, y);
        touch(panel, MotionEvent.ACTION_MOVE, x, y - 25 * scale);
        touch(panel, MotionEvent.ACTION_UP, x, y - 25 * scale);
        assertTrue((Float) ReflectionHelpers.getField(panel, "scroll") > 0);
        assertTrue(panel.showingProcesses());
        touch(panel, MotionEvent.ACTION_DOWN, x, y);
        touch(panel, MotionEvent.ACTION_MOVE, x + 60 * scale, y);
        touch(panel, MotionEvent.ACTION_UP, x + 60 * scale, y);
        assertFalse(panel.showingProcesses());
        assertEquals(width, panel.getMeasuredWidth());
        assertEquals(height, panel.getMeasuredHeight());
    }

    private static void tap(PanelView panel, long time, float x, float y) {
        MotionEvent down = MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(time, time + 20, MotionEvent.ACTION_UP, x, y, 0);
        try {
            assertTrue(panel.onTouchEvent(down));
            assertTrue(panel.onTouchEvent(up));
        } finally {
            down.recycle();
            up.recycle();
        }
    }

    private static PanelProcesses.Row process(int pid, long start, String name) {
        return new PanelProcesses.Row(pid, 10555, start, name, name, PanelProcesses.packageOf(name), 25, 1);
    }

    @Test public void processTabsAndDoubleTapPinTheTargetAcrossRefreshes() {
        PanelView panel = new PanelView(app);
        PanelReader.Frame frame = new PanelReader.Frame(new MetricReader.Snapshot());
        panel.update(frame, null, new NetworkDisplayReader.State(), "ROOT", false, 100, 230, 1000, EnumSet.of(CORES));
        panel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        float scale = ReflectionHelpers.getField(panel, "scale");
        PanelLayout layout = ReflectionHelpers.getField(panel, "layout");
        float x = 75 * scale, head = (layout.coreTop + 8) * scale, y = (layout.coreTop + 26) * scale;
        java.util.List<String> actions = new java.util.ArrayList<>();
        panel.setRowAction((row, appMode) -> actions.add(row.pid + "/" + appMode));
        tap(panel, 100, x, head);
        assertTrue(panel.showingProcesses());
        assertFalse(panel.showingApps());
        PanelProcesses.Row main = process(111, 500, "org.example");
        PanelProcesses.Row child = process(112, 700, "org.example:worker");
        panel.setProcesses(new PanelProcesses.Snapshot(java.util.Arrays.asList(main, child), true, 100));
        tap(panel, 200, x, head);
        assertTrue(panel.showingApps());
        tap(panel, 400, x, y);
        assertTrue(actions.isEmpty());
        tap(panel, 530, x, y);
        assertEquals(java.util.Arrays.asList("111/true"), actions);
        tap(panel, 900, 133 * scale, head);
        assertFalse(panel.showingApps());
        tap(panel, 1100, x, y);
        panel.setProcesses(new PanelProcesses.Snapshot(java.util.Arrays.asList(child), true, 200));
        tap(panel, 1250, x, y);
        assertEquals(1, actions.size());
        tap(panel, 1400, x, y);
        assertEquals(java.util.Arrays.asList("111/true", "112/false"), actions);
        tap(panel, 1700, x, y);
        panel.setProcesses(new PanelProcesses.Snapshot(java.util.Arrays.asList(
                process(112, 800, "org.example:worker")), true, 300));
        tap(panel, 1800, x, y);
        assertEquals(2, actions.size());
        tap(panel, 2000, 22 * scale, head);
        assertFalse(panel.showingProcesses());
    }

    @Test public void stopCommandsAreScopedAndValidateIdentitiesWithoutExecuting() {
        PanelProcesses.Row row = process(125, 929, "test.sample:ui");
        String single = PanelProcessActions.command(row, false);
        assertTrue(single.contains("kill -TERM 125"));
        assertFalse(single.contains("am force-stop"));
        assertTrue(single.contains("/proc/125") && single.contains("929") && single.contains("10555"));
        String appCmd = PanelProcessActions.command(row, true);
        assertTrue(appCmd.contains("am force-stop --user 0 test.sample "));
        assertFalse(appCmd.contains("kill -TERM"));
        for (PanelProcesses.Row invalid : new PanelProcesses.Row[]{
                process(0, 1, "test.sample"), process(1, 1, "test.sample"),
                process(12, -1, "test.sample"), process(12, 20, "bad.name;other"),
                new PanelProcesses.Row(12, 1000, 20, "android.system", "system",
                        "android.system", 1, 1)}) {
            assertThrows(IllegalArgumentException.class, () -> PanelProcessActions.command(invalid, false));
        }
    }

    @Test public void uiFpsIsLabeledAndNeverCarriesBetweenApps() {
        PanelReader reader = new PanelReader();
        java.util.List<String> raw = java.util.Arrays.asList("P|com.miui.home",
                "G|Stats since: 111ns", "G|Total frames rendered: 5", "G|Flags,FrameCompleted,",
                "G|0,1900000000,", "G|0,1950000000,", "G|0,2000000000,");
        PanelReader.Frame desktop = new PanelReader.Frame(new MetricReader.Snapshot());
        reader.readFps(desktop, new PanelRoot.Sample(raw, 2000, 2000000000L), 2030);
        assertEquals(20, desktop.fps, .01f);
        assertTrue(desktop.uiFps);
        PanelReader.Frame idle = new PanelReader.Frame(new MetricReader.Snapshot());
        reader.readFps(idle, new PanelRoot.Sample(raw, 3100, 3100000000L), 3150);
        assertEquals(0, idle.fps, .01f);
        assertTrue(idle.uiFps);
        PanelReader.Frame other = new PanelReader.Frame(new MetricReader.Snapshot());
        reader.readFps(other, new PanelRoot.Sample(java.util.Arrays.asList("P|another.app"), 4200, 4200000000L), 4220);
        assertTrue(Float.isNaN(other.fps));
        PanelReader.Frame game = new PanelReader.Frame(new MetricReader.Snapshot());
        java.util.List<String> both = new java.util.ArrayList<>(raw);
        both.addAll(java.util.Arrays.asList("F|1 1800000000 2", "F|1 1900000000 2", "F|1 2000000000 2", "L|"));
        reader.readFps(game, new PanelRoot.Sample(both, 5100, 2000000000L), 5130);
        assertEquals(10, game.fps, .01f);
        assertFalse(game.uiFps);
    }

    @Test public void leftOnlyCapsuleReplacesBottomRowWithoutAWindowResize() {
        ShadowSettings.setCanDrawOverlays(true);
        CameraDock dock = new CameraDock(app, new android.os.Handler(Looper.getMainLooper()),
                (v, event) -> false, () -> {});
        try {
            CutoutLayout geometry = CutoutLayout.fit(943, 2048, 2.4f,
                    new CutoutLayout.Box(440, 28, 502, 90)).leftOnly(943);
            ReflectionHelpers.setField(dock, "layout", geometry);
            View capsule = ReflectionHelpers.getField(dock, "capsule");
            assertTrue(dock.show(new CutoutLayout.Readout("1.32", "TEMP", "40.1",
                    "-1.56", "0B", "643B", null)));
            assertTrue(capsule.getContentDescription().toString().contains("TEMP 40.1°C NET ↓0B ↑643B"));
            dock.hide(false);
            assertTrue(dock.show(new CutoutLayout.Readout("1.32", "TEMP", "42.5",
                    "-1.56", "2.0K", "114B", null)));
            assertEquals(View.VISIBLE, capsule.getVisibility());
            assertTrue(capsule.getContentDescription().toString().contains("TEMP 42.5°C NET ↓2.0K ↑114B"));
        } finally {
            dock.close();
        }
    }

    @Test public void interruptedDragKeepsBothRowsLiveAndWakeClearsTheGesture() {
        ShadowSettings.setCanDrawOverlays(true);
        prefs.edit().putString(KEY_MODE, MODE_TEMP).putBoolean(KEY_DOCK, true)
                .putBoolean(CameraDock.KEY_LEFT_ONLY, true).apply();
        OverlayMonitorService service = Robolectric.buildService(OverlayMonitorService.class).create().get();
        try {
            // Simulate a dock drag which never receives ACTION_UP or ACTION_CANCEL.
            ReflectionHelpers.setField(service, "draggingOut", true);
            TextView text = ReflectionHelpers.getField(service, "text");
            MetricReader.Snapshot s = new MetricReader.Snapshot();
            NetworkDisplayReader.State rates = new NetworkDisplayReader.State();
            for (int sample = 0; sample < 2; sample++) {
                s.cpuTempC = sample == 0 ? 40.1f : 42.5f;
                rates.downBytesPerSec = sample == 0 ? 0 : 2048;
                rates.upBytesPerSec = sample == 0 ? 643 : 114;
                ReflectionHelpers.callInstanceMethod(service, "updateMetrics", from(MetricReader.Snapshot.class, s),
                        from(RedMagicBridgeReader.State.class, new RedMagicBridgeReader.State()),
                        from(NetworkDisplayReader.State.class, rates));
                assertTrue(text.getText().toString().contains(sample == 0
                        ? "TEMP 40.1°C NET ↓0B ↑643B" : "TEMP 42.5°C NET ↓2.0K ↑114B"));
            }
            BroadcastReceiver screen = ReflectionHelpers.getField(service, "screenState");
            lastTemperatures = new CpuTemperature(cpuScan(), CpuTemperature.HOT);
            screen.onReceive(service, new Intent(Intent.ACTION_SCREEN_OFF));
            assertNull(lastTemperatures);
            assertTrue((Boolean) ReflectionHelpers.getField(service, "paused"));
            screen.onReceive(service, new Intent(Intent.ACTION_SCREEN_ON));
            assertFalse((Boolean) ReflectionHelpers.getField(service, "paused"));
            assertFalse((Boolean) ReflectionHelpers.getField(service, "draggingOut"));
            assertTrue(prefs.getBoolean(CameraDock.KEY_LEFT_ONLY, false));
        } finally {
            service.onDestroy();
        }
    }

    @Test public void liveChangesReleaseKeyboardAndCollapseHiddenRows() {
        ShadowSettings.setCanDrawOverlays(true);
        prefs.edit().putString(KEY_MODE, MODE_PANEL).putInt(KEY_ZOOM, 70).apply();
        OverlayMonitorService service = Robolectric.buildService(OverlayMonitorService.class).create().get();
        try {
            MetricReader.Snapshot s = new MetricReader.Snapshot();
            PanelReader.Frame frame = new PanelReader.Frame(s);
            NetworkDisplayReader.State net = new NetworkDisplayReader.State();
            net.upBytesPerSec = 2048;
            RedMagicBridgeReader.State cooler = new RedMagicBridgeReader.State();
            ReflectionHelpers.callInstanceMethod(service, "showPanel", from(PanelReader.Frame.class, frame),
                    from(String.class, "APP"), from(RedMagicBridgeReader.State.class, cooler),
                    from(NetworkDisplayReader.State.class, net));
            PanelChat chat = ReflectionHelpers.getField(service, "chat");
            WindowManager.LayoutParams lp = ReflectionHelpers.getField(service, "lp");
            View overlay = ReflectionHelpers.getField(service, "overlay");
            PanelView panel = ReflectionHelpers.getField(service, "panel");
            View footer = ReflectionHelpers.getField(service, "footer");
            EditText input = (EditText) chat.getChildAt(0);
            int width = lp.width, height = overlay.getMeasuredHeight();
            input.performClick();
            input.setText("保留");
            DisplayItem.save(prefs, MODE_PANEL, EnumSet.of(POWER, UP));
            assertEquals(View.GONE, chat.getVisibility());
            assertFalse(chat.editing());
            assertTrue((lp.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
            assertEquals(View.GONE, footer.getVisibility());
            assertEquals(width, lp.width);
            assertTrue(overlay.getMeasuredHeight() < height);
            String description = panel.getContentDescription().toString();
            assertTrue(description.contains("功率") && description.contains("上传"));
            assertFalse(description.contains("CPU") || description.contains("下载") || description.contains("FPS"));
            DisplayItem.save(prefs, MODE_PANEL, defaults(MODE_PANEL));
            assertEquals(View.VISIBLE, chat.getVisibility());
            assertEquals("保留", input.getText().toString());
            assertEquals(View.VISIBLE, footer.getVisibility());
            DisplayItem.save(prefs, MODE_FULL, EnumSet.of(UP));
            prefs.edit().putString(KEY_MODE, MODE_FULL).apply();
            ReflectionHelpers.callInstanceMethod(service, "updateMetrics", from(MetricReader.Snapshot.class, s),
                    from(RedMagicBridgeReader.State.class, cooler), from(NetworkDisplayReader.State.class, net));
            assertEquals("NET ↑2KB/s", ((TextView) ReflectionHelpers.getField(service, "text")).getText().toString());
            assertEquals(View.GONE, footer.getVisibility());
        } finally { service.onDestroy(); }
    }
}

