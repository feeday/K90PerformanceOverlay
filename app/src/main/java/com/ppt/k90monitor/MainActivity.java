package com.ppt.k90monitor;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private TextView status;
    private TextView ftpStatus;
    private LinearLayout panelOptions, dockOptions;
    private Button tempMode, fullMode, panelMode;
    private Button cpuSource;
    private CpuTemperatureDialog temperatureDialog;
    private EditText ftpPort;
    private EditText ftpUser;
    private EditText ftpPass;
    private RedMagicBridgeReader bridge;
    private SharedPreferences prefs;

    private static final String KEY_FTP_PORT = "ftp_port";
    private static final String KEY_FTP_USER = "ftp_user";
    private static final String KEY_FTP_PASS = "ftp_pass";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        bridge = new RedMagicBridgeReader(this);
        prefs = getSharedPreferences(OverlayMonitorService.PREFS, MODE_PRIVATE);
        setContentView(buildUi());
        requestNotificationPermissionIfNeeded();
        updateStatus();
        updateFtpStatus();
    }

    @Override protected void onResume() {
        super.onResume();
        updateStatus();
        updateFtpStatus();
    }

    private View buildUi() {
        int pad = dp(20);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(Color.WHITE);
        scroll.addView(root, new ScrollView.LayoutParams(-1, -2));

        TextView title = new TextView(this);
        String installedVersion = "";
        try {
            installedVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        title.setText(getString(R.string.monitor_name) + (installedVersion == null || installedVersion.isEmpty() ? "" : " " + installedVersion));
        title.setTextSize(24);
        title.setTextColor(Color.rgb(20, 20, 20));
        title.setPadding(0, dp(8), 0, dp(8));
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView desc = new TextView(this);
        desc.setText("温度模式可贴合挖孔，全部模式提供文字小窗。融合仪表合并四环、逐核频率与负载、温度、网速和 FTP。三种模式均可免 Root 使用。");
        desc.setTextSize(15);
        desc.setTextColor(Color.DKGRAY);
        desc.setLineSpacing(0, 1.2f);
        desc.setPadding(0, 0, 0, dp(18));
        root.addView(desc, new LinearLayout.LayoutParams(-1, -2));

        status = new TextView(this);
        status.setTextSize(15);
        status.setTextColor(Color.rgb(20, 20, 20));
        status.setPadding(dp(12), dp(12), dp(12), dp(12));
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        Button overlay = makeButton("1. 授权悬浮窗");
        overlay.setOnClickListener(v -> requestOverlayPermission());
        root.addView(overlay, buttonLp());

        root.addView(sectionTitle("2. 选择显示模式"), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        tempMode = makeButton("温度模式");
        tempMode.setOnClickListener(v -> setMode(OverlayMonitorService.MODE_TEMP));
        row.addView(tempMode, weightedButton());
        fullMode = makeButton("全部模式");
        fullMode.setOnClickListener(v -> setMode(OverlayMonitorService.MODE_FULL));
        row.addView(fullMode, weightedButton());
        panelMode = makeButton("融合仪表");
        panelMode.setOnClickListener(v -> setMode(OverlayMonitorService.MODE_PANEL));
        row.addView(panelMode, weightedButton());
        for (Button b : new Button[]{tempMode, fullMode, panelMode}) {
            b.setPadding(dp(2), 0, dp(2), 0);
            b.setTextSize(14);
        }
        root.addView(row, new LinearLayout.LayoutParams(-1, -2));
        Button displayItems = makeButton("自定义显示项");
        displayItems.setOnClickListener(v -> new DisplayOptions(this, prefs, OverlayMonitorService.displayMode(prefs)).show());
        root.addView(displayItems, buttonLp());
        cpuSource = makeButton("");
        cpuSource.setTextSize(14);
        cpuSource.setAllCaps(false);
        updateTemperatureSource();
        cpuSource.setOnClickListener(v -> {
            temperatureDialog = new CpuTemperatureDialog(this, prefs, this::updateTemperatureSource);
            temperatureDialog.show();
        });
        root.addView(cpuSource, buttonLp());
        panelOptions = panelOptions();
        root.addView(panelOptions, new LinearLayout.LayoutParams(-1, -2));

        if (Build.VERSION.SDK_INT >= 30) {
            dockOptions = new LinearLayout(this);
            dockOptions.setOrientation(LinearLayout.VERTICAL);
            root.addView(dockOptions, new LinearLayout.LayoutParams(-1, -2));
            CheckBox dock = new CheckBox(this);
            dock.setText("温度模式贴合挖孔");
            dock.setTextColor(Color.DKGRAY);
            dock.setChecked(OverlayMonitorService.dockEnabled(prefs));
            if (OverlayMonitorService.CENTER_CAMERA) {
                LinearLayout dockRow = new LinearLayout(this);
                dockRow.setGravity(Gravity.CENTER_VERTICAL);
                dockRow.addView(dock, new LinearLayout.LayoutParams(0, -2, 1f));
                Button trim = makeButton("微调");
                trim.setOnClickListener(v -> showCameraTrim());
                dockRow.addView(trim, new LinearLayout.LayoutParams(-2, -2));
                dockOptions.addView(dockRow, new LinearLayout.LayoutParams(-1, -2));
            } else {
                dockOptions.addView(dock, new LinearLayout.LayoutParams(-1, -2));
            }

            CheckBox leftOnly = new CheckBox(this);
            leftOnly.setText("竖屏只在镜头左侧显示（避开右侧状态图标）");
            leftOnly.setTextColor(Color.DKGRAY);
            leftOnly.setChecked(prefs.getBoolean(CameraDock.KEY_LEFT_ONLY, false));
            leftOnly.setOnCheckedChangeListener((button, checked) ->
                    prefs.edit().putBoolean(CameraDock.KEY_LEFT_ONLY, checked).apply());
            leftOnly.setEnabled(dock.isChecked());
            dockOptions.addView(leftOnly, new LinearLayout.LayoutParams(-1, -2));
            dock.setOnCheckedChangeListener((button, checked) -> {
                leftOnly.setEnabled(checked);
                prefs.edit().putBoolean(OverlayMonitorService.KEY_DOCK, checked).apply();
            });

            TextView dockNote = new TextView(this);
            dockNote.setText("CPU 频率 · TEMP 核心温度 · PWR 电池功率 · NET ↓ 下载 ↑ 上传。可自定义温度来源。拖离可自由移动，拖回镜头附近可重新贴合。");
            dockNote.setTextSize(13);
            dockNote.setTextColor(Color.DKGRAY);
            dockNote.setPadding(0, 0, 0, dp(4));
            dockOptions.addView(dockNote, new LinearLayout.LayoutParams(-1, -2));
        }

        Button start = makeButton("3. 开始悬浮监控");
        start.setOnClickListener(v -> startMonitor());
        root.addView(start, buttonLp());

        Button stop = makeButton("停止悬浮监控");
        stop.setOnClickListener(v -> stopService(new Intent(this, OverlayMonitorService.class)));
        root.addView(stop, buttonLp());

        root.addView(sectionTitle("融合仪表 · 对话与朗读"), new LinearLayout.LayoutParams(-1, -2));
        LinearLayout voiceRow = new LinearLayout(this);
        Button voiceSettings = makeButton("语音与 API 设置");
        voiceSettings.setTextSize(14);
        voiceSettings.setOnClickListener(v -> startActivity(new Intent(this, VoiceSettingsActivity.class)));
        voiceRow.addView(voiceSettings, weightedButton());
        Button history = makeButton("对话记录");
        history.setTextSize(14);
        history.setOnClickListener(v -> startActivity(new Intent(this, ChatHistoryActivity.class)));
        voiceRow.addView(history, weightedButton());
        root.addView(voiceRow, new LinearLayout.LayoutParams(-1, -2));
        TextView voiceHint = new TextView(this);
        voiceHint.setText("用系统输入法输入问题。简版和较窄的仪表点输入框末端的小话筒，宽版点「语音发送」，即可发送并朗读回答。对话记录支持查看、导入、导出和清空。");
        voiceHint.setTextSize(13);
        voiceHint.setTextColor(Color.DKGRAY);
        root.addView(voiceHint, new LinearLayout.LayoutParams(-1, -2));
        Button backup = makeButton("APK 导出备份");
        backup.setOnClickListener(v -> startActivity(new Intent(this, BackupActivity.class)));
        root.addView(backup, buttonLp());

        root.addView(sectionTitle("CPU 压力测试"), new LinearLayout.LayoutParams(-1, -2));
        Button stress = makeButton("进入 CPU 压力测试");
        stress.setOnClickListener(v -> startActivity(new Intent(this, StressTestActivity.class)));
        root.addView(stress, buttonLp());

        TextView stressNote = new TextView(this);
        stressNote.setText("支持 30 秒至 1 小时、单/双/全线程压测；逐核心频率、系统限频、温度传感器、可选只读 Root、吞吐及 CSV 导出。");
        stressNote.setTextSize(13);
        stressNote.setTextColor(Color.GRAY);
        stressNote.setPadding(0, dp(8), 0, dp(10));
        root.addView(stressNote, new LinearLayout.LayoutParams(-1, -2));

        root.addView(sectionTitle("红魔散热器（可选）"), new LinearLayout.LayoutParams(-1, -2));
        Button refresh = makeButton("刷新红魔数据状态");
        refresh.setOnClickListener(v -> updateStatus());
        root.addView(refresh, buttonLp());

        Button copyStart = makeButton("可选：复制 AYA 桥接启动命令");
        copyStart.setOnClickListener(v -> copy(bridge.shellStartCommand(), "桥接启动命令已复制"));
        root.addView(copyStart, buttonLp());

        root.addView(sectionTitle("FTP 文件传输"), new LinearLayout.LayoutParams(-1, -2));
        ftpStatus = new TextView(this);
        ftpStatus.setTextSize(14);
        ftpStatus.setTextColor(Color.DKGRAY);
        ftpStatus.setPadding(dp(10), dp(8), dp(10), dp(8));
        root.addView(ftpStatus, new LinearLayout.LayoutParams(-1, -2));

        ftpPort = makeInput("端口，例如 2121");
        ftpPort.setInputType(InputType.TYPE_CLASS_NUMBER);
        ftpPort.setText(String.valueOf(prefs.getInt(KEY_FTP_PORT, 2121)));
        root.addView(ftpPort, inputLp());

        ftpUser = makeInput("用户名");
        ftpUser.setText(prefs.getString(KEY_FTP_USER, "k90"));
        root.addView(ftpUser, inputLp());

        ftpPass = makeInput("密码");
        ftpPass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        ftpPass.setText(prefs.getString(KEY_FTP_PASS, "123456"));
        root.addView(ftpPass, inputLp());

        Button storage = makeButton("授权访问手机全部文件");
        storage.setOnClickListener(v -> requestAllFilesAccess());
        root.addView(storage, buttonLp());

        LinearLayout ftpButtons = new LinearLayout(this);
        ftpButtons.setOrientation(LinearLayout.HORIZONTAL);
        Button ftpStart = makeButton("启动 FTP");
        ftpStart.setOnClickListener(v -> startFtp());
        ftpButtons.addView(ftpStart, weightedButton());
        Button ftpStop = makeButton("停止 FTP");
        ftpStop.setOnClickListener(v -> stopFtp());
        ftpButtons.addView(ftpStop, weightedButton());
        root.addView(ftpButtons, new LinearLayout.LayoutParams(-1, -2));

        Button copyFtp = makeButton("复制 FTP 地址");
        copyFtp.setOnClickListener(v -> {
            int port = FtpServerService.isRunning() ? FtpServerService.getRunningPort() : readPort();
            copy("ftp://" + FtpServerService.getLanIp() + ":" + port, "FTP 地址已复制");
        });
        root.addView(copyFtp, buttonLp());

        TextView note = new TextView(this);
        note.setText("全部模式和展开的融合仪表可在悬浮窗底部开关 FTP。温度模式最多两行，网速按 1024 进位，B/K/M/G 分别表示 B/s、KB/s、MB/s、GB/s。长按悬浮窗可关闭监控。");
        note.setTextSize(13);
        note.setTextColor(Color.GRAY);
        note.setPadding(0, dp(16), 0, dp(16));
        root.addView(note, new LinearLayout.LayoutParams(-1, -2));
        return scroll;
    }

    private LinearLayout panelOptions() {
        LinearLayout options = new LinearLayout(this);
        options.setOrientation(LinearLayout.VERTICAL);
        options.setPadding(dp(8), dp(4), dp(8), dp(8));
        options.setBackgroundColor(0xffedf5f8);
        CheckBox su = new CheckBox(this);
        su.setText("可选 Root 增强（仅融合仪表）");
        su.setTextColor(0xff16344b);
        su.setChecked(prefs.getBoolean(OverlayMonitorService.KEY_ROOT, false));
        su.setOnCheckedChangeListener((v, checked) ->
                prefs.edit().putBoolean(OverlayMonitorService.KEY_ROOT, checked).apply());
        options.addView(su, new LinearLayout.LayoutParams(-1, -2));

        TextView hint = new TextView(this);
        hint.setText("开启 Root 后可读取硬件、前台帧率和进程。点逐核表头进入列表，切换应用 / 全部进程，上下滑动查看。双击普通应用或进程并确认后关闭。\n"
                + "UI FPS 为前台界面绘制帧率。点表格外区域收起或展开，拖动定位，长按松开关闭。电池功率充电为正，耗电为负。");
        hint.setTextSize(13);
        hint.setTextColor(0xff455d70);
        hint.setPadding(dp(6), dp(3), dp(6), dp(6));
        options.addView(hint, new LinearLayout.LayoutParams(-1, -2));

        Button size = makeButton("仪表大小  " + prefs.getInt(OverlayMonitorService.KEY_ZOOM, 90) + "%");
        size.setTextSize(14);
        size.setOnClickListener(v -> {
            int[] levels = {70, 80, 90, 100, 115, 130};
            String[] labels = {"70%", "80%", "90%（默认）", "100%", "115%", "130%"};
            int selected = 2;
            for (int i = 0; i < levels.length; i++)
                if (levels[i] == prefs.getInt(OverlayMonitorService.KEY_ZOOM, 90)) selected = i;
            new AlertDialog.Builder(this).setTitle("仪表大小")
                    .setSingleChoiceItems(labels, selected, (dialog, i) -> {
                        prefs.edit().putInt(OverlayMonitorService.KEY_ZOOM, levels[i]).apply();
                        size.setText("仪表大小  " + levels[i] + "%");
                        dialog.dismiss();
                    }).setNegativeButton("取消", null).show();
        });
        options.addView(size, new LinearLayout.LayoutParams(-1, -2));
        return options;
    }

    private void updateTemperatureSource() {
        cpuSource.setText("CPU 温度来源 · " + CpuTemperature.label(OverlayMonitorService.temperatureMode(prefs)));
    }

    @Override protected void onDestroy() {
        if (temperatureDialog != null) temperatureDialog.dismiss();
        super.onDestroy();
    }

    private void showCameraTrim() {
        LinearLayout controls = new LinearLayout(this);
        controls.setPadding(dp(12), 0, dp(12), 0);
        Button up = makeButton("上移 1 px");
        Button reset = makeButton("复位");
        Button down = makeButton("下移 1 px");
        for (Button b : new Button[]{up, reset, down}) {
            b.setTextSize(14);
            b.setPadding(dp(2), 0, dp(2), 0);
            controls.addView(b, weightedButton());
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setMessage((OverlayMonitorService.DEVICE == CutoutLayout.Device.K90
                        ? "默认上移半个数字高度。" : "默认对齐镜头中心。")
                        + "贴合时调整立即生效，横屏自动换向，靠近屏幕边缘时自动限位。")
                .setView(controls)
                .setPositiveButton("完成", null)
                .create();
        Runnable update = () -> {
            int px = prefs.getInt(CameraDock.trimKey(), 0);
            String offset = px == 0 ? "默认" : (px > 0 ? "额外上移 " : "额外下移 ") + Math.abs(px) + " px";
            dialog.setTitle("挖孔位置 · " + offset);
            up.setEnabled(px < CameraDock.MAX_TRIM);
            down.setEnabled(px > -CameraDock.MAX_TRIM);
            reset.setEnabled(px != 0);
        };
        View.OnClickListener adjust = v -> {
            int px = prefs.getInt(CameraDock.trimKey(), 0);
            prefs.edit().putInt(CameraDock.trimKey(), v == reset ? 0 : px + (v == up ? 1 : -1)).apply();
            update.run();
        };
        up.setOnClickListener(adjust);
        reset.setOnClickListener(adjust);
        down.setOnClickListener(adjust);
        update.run();
        dialog.show();
    }

    private TextView sectionTitle(String value) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(18);
        t.setTextColor(Color.BLACK);
        t.setPadding(0, dp(22), 0, dp(5));
        return t;
    }

    private EditText makeInput(String hint) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(16);
        e.setSingleLine(true);
        return e;
    }

    private LinearLayout.LayoutParams inputLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54));
        lp.topMargin = dp(6);
        return lp;
    }

    private void setMode(String mode) {
        prefs.edit().putString(OverlayMonitorService.KEY_MODE, mode).apply();
        Toast.makeText(this, "已切换至" + OverlayMonitorService.modeName(mode), Toast.LENGTH_SHORT).show();
        updateStatus();
    }

    private Button makeButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(16);
        b.setAllCaps(false);
        return b;
    }

    private LinearLayout.LayoutParams buttonLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54));
        lp.topMargin = dp(10);
        return lp;
    }

    private LinearLayout.LayoutParams weightedButton() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(54), 1f);
        lp.setMargins(dp(2), dp(5), dp(2), dp(5));
        return lp;
    }

    private void copy(String value, String toast) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("command", value));
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show();
    }

    private void requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "悬浮窗权限已开启", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) {
            Toast.makeText(this, "已具备文件访问权限", Toast.LENGTH_SHORT).show();
            updateFtpStatus();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (Throwable e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private void startMonitor() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授权悬浮窗权限", Toast.LENGTH_LONG).show();
            requestOverlayPermission();
            return;
        }
        Intent i = new Intent(this, OverlayMonitorService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        Toast.makeText(this, "悬浮监控已启动", Toast.LENGTH_SHORT).show();
    }

    private int readPort() {
        int port = 2121;
        try { port = Integer.parseInt(ftpPort.getText().toString().trim()); } catch (Throwable ignored) { }
        if (port < 1024 || port > 65535) port = 2121;
        return port;
    }

    private void startFtp() {
        int port = readPort();
        String user = ftpUser.getText().toString().trim();
        String pass = ftpPass.getText().toString();
        if (user.isEmpty()) user = "k90";
        if (pass.isEmpty()) pass = "123456";

        prefs.edit().putInt(KEY_FTP_PORT, port).putString(KEY_FTP_USER, user).putString(KEY_FTP_PASS, pass).apply();
        Intent i = new Intent(this, FtpServerService.class);
        i.putExtra(FtpServerService.EXTRA_PORT, port);
        i.putExtra(FtpServerService.EXTRA_USER, user);
        i.putExtra(FtpServerService.EXTRA_PASS, pass);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        Toast.makeText(this, "FTP 正在启动", Toast.LENGTH_SHORT).show();
        ftpStatus.postDelayed(this::updateFtpStatus, 500);
    }

    private void stopFtp() {
        Intent i = new Intent(this, FtpServerService.class).setAction(FtpServerService.ACTION_STOP);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        Toast.makeText(this, "FTP 已停止", Toast.LENGTH_SHORT).show();
        ftpStatus.postDelayed(this::updateFtpStatus, 300);
    }

    private void updateFtpStatus() {
        if (ftpStatus == null) return;
        boolean allFiles = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
        if (FtpServerService.isRunning()) {
            ftpStatus.setText("状态：运行中 ✓\n地址：ftp://" + FtpServerService.getLanIp() + ":" + FtpServerService.getRunningPort() +
                    "\n共享目录：" + FtpServerService.getRunningRoot() +
                    "\n全部文件权限：" + (allFiles ? "已授权 ✓" : "未授权"));
        } else {
            ftpStatus.setText("状态：未启动\n本机 IP：" + FtpServerService.getLanIp() +
                    "\n全部文件权限：" + (allFiles ? "已授权 ✓" : "未授权（将只共享应用 ftp 文件夹）"));
        }
    }

    private void updateStatus() {
        if (status == null || bridge == null) return;
        RedMagicBridgeReader.State s = bridge.read();
        String rmState = (!s.fileExists || s.stale || s.fanRpm < 0) ? "无实时数据" : "实时数据 ✓";
        String mode = OverlayMonitorService.displayMode(prefs);
        boolean dashboard = OverlayMonitorService.MODE_PANEL.equals(mode);
        panelOptions.setVisibility(dashboard ? View.VISIBLE : View.GONE);
        if (dockOptions != null) dockOptions.setVisibility(OverlayMonitorService.MODE_TEMP.equals(mode) ? View.VISIBLE : View.GONE);
        Button selected = dashboard ? panelMode : OverlayMonitorService.MODE_TEMP.equals(mode) ? tempMode : fullMode;
        for (Button b : new Button[]{tempMode, fullMode, panelMode}) {
            b.setSelected(b == selected);
            b.setTextColor(b == selected ? Color.WHITE : 0xff27465b);
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    b == selected ? 0xff135f66 : 0xffe5eef3));
        }
        status.setText("悬浮窗权限：" + (Settings.canDrawOverlays(this) ? "已开启 ✓" : "未开启 ✗") +
                "\n显示模式：" + OverlayMonitorService.modeName(mode) +
                "\nCPU 压力测试：已集成 ✓" +
                "\nFTP：" + (FtpServerService.isRunning() ? "运行中 ✓" : "未启动") +
                "\n红魔扩展：" + rmState);
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
