package com.ppt.k90monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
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

    @Test public void averageUsesSelectedComponentsOnceAndExcludesCooler() {
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.batteryTempC = 32;
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(new CpuDiagnostics.Zone("", "cpu0", "27000", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("", "cpu7", "37000", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("", "GPU", "35000", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("", "dram", "40000", "APP"));
        hw.zones.add(new CpuDiagnostics.Zone("", "ddr-limit", "98000", "APP"));
        s.addHardware(hw);
        NetworkDisplayReader.State n = new NetworkDisplayReader.State();
        n.upBytesPerSec = 0;
        EnumSet<DisplayItem> items = defaults(MODE_TEMP);
        assertEquals("36°", readout(s, n, -15, items).average);
        items.remove(DDR);
        assertEquals("35°", readout(s, n, -15, items).average);
        assertEquals("40°", readout(s, n, -15, EnumSet.of(DDR)).average);
        assertEquals("↑0B", readout(s, n, -15, EnumSet.of(UP)).text());
        assertEquals("—", readout(new MetricReader.Snapshot(), n, -15, items).average);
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

