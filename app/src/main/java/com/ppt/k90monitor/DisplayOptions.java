package com.ppt.k90monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.EnumMap;
import java.util.EnumSet;

import static com.ppt.k90monitor.DisplayItem.*;
import static com.ppt.k90monitor.OverlayMonitorService.MODE_PANEL;
import static com.ppt.k90monitor.OverlayMonitorService.MODE_TEMP;

/** Edits a local selection. Cancel never changes the running overlay or an active conversation. */
final class DisplayOptions {
    private final Activity activity;
    private final SharedPreferences prefs;
    private final String mode;
    private final EnumSet<DisplayItem> selected;
    private final EnumMap<DisplayItem, CheckBox> checks = new EnumMap<>(DisplayItem.class);
    private final LinearLayout body;
    private final AlertDialog dialog;
    private final TextView notice;
    private View preview;
    private RadioGroup sources;

    DisplayOptions(Activity activity, SharedPreferences prefs, String mode) {
        this.activity = activity;
        this.prefs = prefs;
        this.mode = mode;
        selected = DisplayItem.read(prefs, mode);
        ScrollView scroll = new ScrollView(activity);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(18), dp(6), dp(18), dp(8));
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        dialog = new AlertDialog.Builder(activity)
                .setTitle(OverlayMonitorService.modeName(mode) + " · 显示项")
                .setView(scroll)
                .setPositiveButton("应用", (d, which) -> DisplayItem.save(prefs, mode, selected))
                .setNegativeButton("取消", null)
                .setNeutralButton("恢复默认", null).create();
        notice = note("");
        if (MODE_PANEL.equals(mode)) {
            if (!CpuTemperature.HOT.equals(OverlayMonitorService.temperatureMode(prefs))) {
                CpuDiagnostics.Reading previewScan = new CpuDiagnostics.Reading();
                previewScan.zones.add(new CpuDiagnostics.Zone("thermal_zone5", "cpu-0-0-0", "36500", "APP"));
                previewScan.zones.add(new CpuDiagnostics.Zone("thermal_zone6", "cpu-0-0-1", "37000", "APP"));
                previewScan.zones.add(new CpuDiagnostics.Zone("thermal_zone7", "cpu-0-1-0", "38100", "APP"));
                example.cpuSensors = new CpuTemperature(previewScan, CpuTemperature.MIDDLE);
            }
            TextView hint = note("示例数据 · 点按仪表切换简版和展开版");
            hint.setGravity(Gravity.CENTER);
            preview = new PanelPreview(activity);
            body.addView(preview, new LinearLayout.LayoutParams(-2, -2));
        } else if (MODE_TEMP.equals(mode)) {
            preview = new DockPreview(activity);
            body.addView(preview, new LinearLayout.LayoutParams(-1, dp(44)));
            note("示例数据。TEMP 使用首页选择的 CPU 温度来源，也可改选其他部件。PWR 为电池功率，充电为正，放电为负。");
        }
        for (DisplayItem item : DisplayItem.choices(mode)) {
            if (MODE_PANEL.equals(mode)) {
                if (item == CPU) heading("仪表环");
                if (item == CPU_TEMP) heading("温度和内存");
                if (item == CORES) heading("详细读数");
                if (item == CHAT) heading("操作区");
            }
            if (MODE_TEMP.equals(mode)) {
                if (item == CPU_TEMP) addTemperatureSources();
                if (temperatures().contains(item)) continue;
                if (item == POWER) heading("功率、网速和扩展");
            }
            CheckBox check = new CheckBox(activity);
            check.setText(MODE_TEMP.equals(mode) && item == COOLER ? "背夹温度（仅自由小窗）" : item.label);
            check.setTextSize(15);
            check.setTextColor(0xff20384a);
            check.setMinHeight(dp(43));
            check.setChecked(selected.contains(item));
            check.setOnCheckedChangeListener((button, checked) -> {
                if (checked) selected.add(item);
                else selected.remove(item);
                refresh();
            });
            checks.put(item, check);
            body.addView(check, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void addTemperatureSources() {
        heading("温度来源 · 单选");
        sources = new RadioGroup(activity);
        body.addView(sources, new LinearLayout.LayoutParams(-1, -2));
        for (DisplayItem item : temperatures()) {
            addSource(item, switch (item) {
                case CPU_TEMP -> "TEMP   CPU 温度";
                case GPU_TEMP -> "GPU     图形处理器";
                case BAT_TEMP -> "BAT      电池";
                default -> "DDR     内存";
            });
        }
        addSource(null, "隐藏温度");
        selectSource(temperatureSource(selected));
        sources.setOnCheckedChangeListener((group, id) -> {
            RadioButton source = group.findViewById(id);
            selected.removeAll(temperatures());
            if (source != null && source.getTag() != null) selected.add((DisplayItem) source.getTag());
            refresh();
        });
    }

    private void addSource(DisplayItem item, String title) {
        RadioButton source = new RadioButton(activity);
        source.setId(View.generateViewId());
        source.setTag(item);
        source.setText(title);
        source.setMinHeight(dp(42));
        source.setTextColor(0xff20384a);
        source.setTextSize(15);
        sources.addView(source, new RadioGroup.LayoutParams(-1, -2));
    }

    private void selectSource(DisplayItem item) {
        for (int i = 0; i < sources.getChildCount(); i++) {
            View source = sources.getChildAt(i);
            if (source.getTag() == item) {
                sources.check(source.getId());
                return;
            }
        }
    }

    void show() {
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            EnumSet<DisplayItem> defaults = DisplayItem.defaults(mode);
            if (sources != null) selectSource(temperatureSource(defaults));
            checks.forEach((item, check) -> check.setChecked(defaults.contains(item)));
        });
        refresh();
    }

    private void refresh() {
        boolean valid = DisplayItem.usable(selected);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(valid);
        notice.setText(valid ? "仅应用于当前模式，隐藏后自动重排。" : "请至少保留一项主要读数或对话输入条。");
        notice.setTextColor(valid ? 0xff52677c : 0xffa53529);
        if (checks.containsKey(INSTRUCTIONS)) checks.get(INSTRUCTIONS).setEnabled(selected.contains(CORES));
        if (preview != null) {
            preview.setVisibility(valid ? View.VISIBLE : View.GONE);
            preview.requestLayout();
            preview.invalidate();
        }
    }

    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private TextView note(String text) {
        TextView label = new TextView(activity);
        label.setText(text);
        label.setTextColor(0xff52677c);
        label.setTextSize(13);
        label.setPadding(dp(4), dp(4), dp(4), dp(7));
        body.addView(label, new LinearLayout.LayoutParams(-1, -2));
        return label;
    }

    private void heading(String title) {
        TextView label = note(title);
        label.setTextColor(0xff135f66);
        label.setPadding(dp(4), dp(13), dp(4), dp(2));
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    private final MetricReader.Snapshot example = new MetricReader.Snapshot();
    private final NetworkDisplayReader.State network = new NetworkDisplayReader.State();
    {
        example.cpuFreqMHz = 1560;
        example.cpuUsage = 19;
        example.cpuTempC = 37;
        example.gpuUsage = 28;
        example.gpuTempC = 35;
        example.batteryLevel = 94;
        example.batteryTempC = 32;
        example.volts = 4.28f;
        example.microamps = 472000;
        example.flow = PanelCounters.Flow.DISCHARGING;
        example.memUsage = 56;
        example.memTotalBytes = 15891378995L;
        example.memUsedBytes = 8899172237L;
        example.ddrC = 36;
        network.downBytesPerSec = 114 * 1024;
        network.upBytesPerSec = 2765;
    }

    private final class DockPreview extends View {
        private final CapsulePainter painter = new CapsulePainter();
        DockPreview(Context context) { super(context); }
        @Override protected void onDraw(Canvas c) {
            CutoutLayout geometry = CutoutLayout.fit(944, 2048, 2.4f, CutoutLayout.estimate(CutoutLayout.Device.K100_PRO_MAX, 944, 2048, 0, 120));
            CutoutLayout.Readout data = OverlayMonitorService.readout(example, network, Float.NaN, selected);
            float scale = Math.min(getWidth() / (float) geometry.frame.width(), dp(32) / (float) geometry.frame.height());
            if (prefs.getBoolean(CameraDock.KEY_LEFT_ONLY, false)) geometry = geometry.leftOnly(944);
            geometry = geometry.forReadout(data);
            c.save();
            c.translate((getWidth() - geometry.frame.width() * scale) / 2,
                    (getHeight() - geometry.frame.height() * scale) / 2);
            c.scale(scale, scale);
            painter.draw(c, geometry, data, 25.2f);
            c.restore();
        }
    }

    /** Shares the overlay renderer and input geometry, without taking focus or sending anything. */
    private final class PanelPreview extends LinearLayout {
        private final PanelReader.Frame frame = new PanelReader.Frame(example);
        private final PanelView panel;
        private final PanelChat chat;
        private final TextView footer;
        private boolean folded = true;

        PanelPreview(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER_HORIZONTAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(10));
            bg.setColor(0xff101b29);
            setBackground(bg);
            for (int i = 0; i < 8; i++) {
                CpuDiagnostics.Core core = new CpuDiagnostics.Core(i);
                core.cur = i < 6 ? 557000 : 1560000;
                core.policy = i < 6 ? "little" : "big";
                frame.cores.put(i, core);
                frame.loads.put(i, (i * 23f + 12) % 61);
            }
            panel = new PanelView(context);
            panel.setVisibility(VISIBLE);
            addView(panel, new LayoutParams(-2, -2));
            chat = new PanelChat(context, focus -> {}, listener -> { throw new IllegalStateException(); });
            chat.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            addView(chat, new LayoutParams(-1, -2));
            footer = new TextView(context);
            footer.setText("FTP 关");
            footer.setTextColor(0xff8dd8ff);
            footer.setTextSize(10);
            footer.setPadding(dp(9), 0, 0, dp(4));
            addView(footer, new LayoutParams(-1, -2));
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            setOnClickListener(v -> { folded = !folded; requestLayout(); });
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) { return true; }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int zoom = prefs.getInt(OverlayMonitorService.KEY_ZOOM, 90);
            int width = Math.max(1, Math.min(MeasureSpec.getSize(widthSpec), dp(PanelView.WIDTH) * zoom / 100));
            panel.update(frame, null, network, "APP", folded, zoom, width, Integer.MAX_VALUE, selected.clone());
            chat.setVisibility(selected.contains(CHAT) ? VISIBLE : GONE);
            chat.fit(folded, width);
            footer.setVisibility(!folded && selected.contains(FTP) ? VISIBLE : GONE);
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightSpec);
        }
    }
}
