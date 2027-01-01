package com.ppt.k90monitor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

import static com.ppt.k90monitor.CpuDiagnostics.Zone;

/** Explicit, timestamped snapshots. The list stays still while the user picks a sensor. */
final class CpuTemperatureDialog {
    private final Activity activity;
    private final AlertDialog dialog;
    private final RadioGroup choices;
    private final TextView status;
    private String choice;
    private boolean closed;

    CpuTemperatureDialog(Activity activity, SharedPreferences prefs, Runnable changed) {
        this.activity = activity;
        choice = OverlayMonitorService.temperatureMode(prefs);
        int pad = Math.round(18 * activity.getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(pad, pad / 2, pad, pad / 2);
        scroll.addView(body);
        status = new TextView(activity);
        status.setTextSize(14);
        status.setTextColor(0xff395365);
        body.addView(status);
        choices = new RadioGroup(activity);
        body.addView(choices);
        dialog = new AlertDialog.Builder(activity)
                .setTitle("CPU 温度来源")
                .setView(scroll)
                .setPositiveButton("应用", (d, which) -> {
                    prefs.edit().putString(CpuTemperature.KEY, choice).apply();
                    changed.run();
                })
                .setNeutralButton("刷新读数", null)
                .setNegativeButton("取消", null).create();
        dialog.setOnDismissListener(d -> closed = true);
    }

    void show() {
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> refresh());
        refresh();
    }

    void dismiss() {
        closed = true;
        dialog.dismiss();
    }

    private void refresh() {
        CpuTemperature current = OverlayMonitorService.lastTemperatures;
        if (current != null) {
            long age = System.currentTimeMillis() - current.sampledAt;
            if (age >= 0 && age <= 2500) {
                render(current, "悬浮窗快照");
                return;
            }
        }
        // No active overlay. Use ordinary access only, without starting the service or requesting su.
        status.setText("正在读取 CPU 测点…");
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(false);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        String mode = choice;
        new Thread(() -> {
            CpuDiagnostics.Reading reading = new CpuDiagnostics.Reading();
            try {
                CpuDiagnostics.readZones(reading, true, null);
            } catch (RuntimeException ignored) {
                reading.zones.clear();
            }
            CpuTemperature scan = new CpuTemperature(reading, mode);
            activity.runOnUiThread(() -> {
                if (!closed && !activity.isDestroyed() && dialog.isShowing()) render(scan, "普通权限快照");
            });
        }, "cpu-temperature-preview").start();
    }

    private void render(CpuTemperature scan, String origin) {
        String time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(scan.sampledAt));
        String help = origin + "  " + time
                + "\n核心测点按温度排序，取中间的实测值。偶数个时取中间偏高的一项。"
                + "\n可锁定下方单个测点。SRC 为编号，HOT 为最高温。压力测试始终按最高温保护。";
        if (scan.hot == null) help += "\n未读到有效 CPU 测点，温度显示 —。";
        status.setText(help);
        choices.removeAllViews();
        add(CpuTemperature.MIDDLE, "核心中间读数", scan.middle);
        add(CpuTemperature.HOT, "最高温度 · v7.9", scan.hot);
        boolean found = CpuTemperature.MIDDLE.equals(choice) || CpuTemperature.HOT.equals(choice);
        for (Zone z : scan.sensors) {
            String key = scan.key(z);
            found |= key.equals(choice);
            add(key, z.type, z);
        }
        if (!found) add(choice, "已锁定 · " + choice, null);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setEnabled(true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
    }

    private void add(String key, String label, Zone z) {
        RadioButton button = new RadioButton(activity);
        button.setId(android.view.View.generateViewId());
        button.setTag(key);
        String details = z == null ? "不可读" : CpuTemperature.id(z) + "  ·  " + z.access;
        button.setText(label + "    " + CpuTemperature.degrees(z) + "\n" + details);
        button.setTextSize(14);
        button.setTextColor(0xff193749);
        button.setMinHeight(Math.round(54 * activity.getResources().getDisplayMetrics().density));
        button.setOnClickListener(v -> choice = key);
        choices.addView(button, new RadioGroup.LayoutParams(-1, -2));
        if (key.equals(choice)) choices.check(button.getId());
        if (!CpuTemperature.HOT.equals(key) && (z == null || !Float.isFinite(z.temp))) {
            button.setEnabled(false);
            button.setTextColor(0xff73818d);
        }
    }
}
