package com.ppt.k90monitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.Toast;

/** A launch button only. All microphone access belongs to the visible TalkActivity. */
public final class MicOverlayService extends Service {
    private static final String CHANNEL = "k90_mic_button";
    static volatile boolean running;
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private SharedPreferences prefs;
    private View button;
    private int maxX, maxY;
    private String key;

    static void start(Context context) {
        try { context.startForegroundService(new Intent(context, MicOverlayService.class)); }
        catch (RuntimeException e) { Toast.makeText(context, "请回到应用前台再开启话筒。", Toast.LENGTH_LONG).show(); }
    }

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "悬浮话筒", NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent talk = PendingIntent.getActivity(this, 104, TalkActivity.intent(this, false), flags);
        PendingIntent hide = PendingIntent.getService(this, 105, new Intent(this, MicOverlayService.class)
                .setAction("hide"), flags);
        startForeground(9003, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("K90 悬浮话筒")
                .setContentText("点击打开语音助手 · 待机不收音").setContentIntent(talk).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "隐藏话筒", hide).build()).build());
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        wm = getSystemService(WindowManager.class);
        prefs = getSharedPreferences("mic_button", MODE_PRIVATE);
        int size = Math.round(48 * getResources().getDisplayMetrics().density);
        lp = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        restorePosition();
        button = new MicButton(this);
        button.setContentDescription("K90 语音助手，点按说话，拖动定位，长按隐藏");
        button.setOnClickListener(v -> {
            try { startActivity(TalkActivity.intent(this, false)); }
            catch (RuntimeException e) { toast("请从通知栏打开语音助手，并允许后台弹出界面。"); }
        });
        button.setOnTouchListener(new View.OnTouchListener() {
            private float x, y;
            private int startX, startY;
            private boolean dragging;
            private final int slop = ViewConfiguration.get(MicOverlayService.this).getScaledTouchSlop();
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        x = e.getRawX(); y = e.getRawY(); startX = lp.x; startY = lp.y;
                        dragging = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - x, dy = e.getRawY() - y;
                        if (!dragging && Math.hypot(dx, dy) < slop) return true;
                        dragging = true;
                        lp.x = Math.max(0, Math.min(maxX, startX + Math.round(dx)));
                        lp.y = Math.max(0, Math.min(maxY, startY + Math.round(dy)));
                        move();
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (dragging) {
                            prefs.edit().putFloat(key + "x", lp.x / (float) Math.max(1, maxX))
                                    .putFloat(key + "y", lp.y / (float) Math.max(1, maxY)).apply();
                        } else if (e.getEventTime() - e.getDownTime() >= 650) {
                            toast("已隐藏悬浮话筒");
                            stopSelf();
                        } else v.performClick();
                        return true;
                    default: return true;
                }
            }
        });
        try { wm.addView(button, lp); running = true; }
        catch (RuntimeException e) { toast("无法显示话筒，请检查悬浮窗权限。"); stopSelf(); }
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }

    private void restorePosition() {
        int w = getResources().getDisplayMetrics().widthPixels, h = getResources().getDisplayMetrics().heightPixels;
        if (Build.VERSION.SDK_INT >= 30) try {
            WindowMetrics metrics = wm.getCurrentWindowMetrics();
            android.graphics.Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            w = metrics.getBounds().width() - insets.left - insets.right;
            h = metrics.getBounds().height() - insets.top - insets.bottom;
        } catch (RuntimeException ignored) { }
        key = w > h ? "land" : "port";
        maxX = Math.max(0, w - lp.width);
        maxY = Math.max(0, h - lp.height);
        lp.x = Math.round(maxX * prefs.getFloat(key + "x", .96f));
        lp.y = Math.round(maxY * prefs.getFloat(key + "y", .75f));
    }

    private void move() {
        try { wm.updateViewLayout(button, lp); } catch (RuntimeException e) { stopSelf(); }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (running) { restorePosition(); move(); }
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "hide".equals(i.getAction())) stopSelf();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        if (wm != null && button != null) try { wm.removeView(button); } catch (RuntimeException ignored) { }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private static final class MicButton extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        MicButton(Context context) { super(context); }
        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth() / 48f, getHeight() / 48f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xed101b29);
            c.drawCircle(24, 24, 22, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.4f);
            p.setColor(0xff54e2bc);
            c.drawCircle(24, 24, 21, p);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xffedf9ff);
            c.drawRoundRect(19, 10.5f, 29, 27.5f, 5, 5, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(2.4f);
            p.setColor(0xff54e2bc);
            c.drawArc(14.5f, 12.5f, 33.5f, 31.5f, 0, 180, false, p);
            c.drawLine(24, 32, 24, 36, p);
            c.drawLine(19.5f, 36, 28.5f, 36, p);
            c.restore();
        }
    }
}
