package com.ppt.k90monitor;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

/** Only foreground setup screens may ask for permission or start the microphone FGS. */
final class MicSetup {
    private static final int RECORD = 1772;
    private final Activity owner;
    private final Runnable refresh;
    private boolean pendingOverlay, pendingRecord, pendingStart;

    MicSetup(Activity owner, Runnable refresh) {
        this.owner = owner;
        this.refresh = refresh;
    }

    void enable() {
        if (pendingOverlay || pendingRecord) return;
        if (!Settings.canDrawOverlays(owner)) {
            pendingOverlay = true;
            try {
                owner.startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + owner.getPackageName())));
            } catch (RuntimeException e) {
                pendingOverlay = false;
                report("请在系统设置中允许本应用显示悬浮窗。");
            }
        } else if (owner.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRecord = true;
            owner.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD);
        } else start();
    }

    void onPermission(int code, int[] results) {
        if (code != RECORD || !pendingRecord) return;
        pendingRecord = false;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            pendingStart = true;
            owner.getWindow().getDecorView().post(this::whenVisible);
        } else report("未开启话筒。请在应用权限中允许使用麦克风，再点开启。");
    }

    void whenVisible() {
        if (owner.isFinishing() || owner.isDestroyed() || !owner.hasWindowFocus()) return;
        if (pendingOverlay) {
            pendingOverlay = false;
            if (Settings.canDrawOverlays(owner)) enable();
            else report("未开启话筒，请允许显示悬浮窗。");
        } else if (pendingStart) {
            pendingStart = false;
            enable();
        }
    }

    private void start() {
        try {
            owner.startForegroundService(new Intent(owner, MicOverlayService.class));
            owner.getWindow().getDecorView().postDelayed(refresh, 400);
        } catch (RuntimeException e) { report("话筒启动失败，请在应用前台检查录音权限后重试。"); }
    }

    private void report(String message) { Toast.makeText(owner, message, Toast.LENGTH_LONG).show(); }
}
