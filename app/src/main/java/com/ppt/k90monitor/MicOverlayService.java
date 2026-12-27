package com.ppt.k90monitor;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import com.ppt.k90monitor.VoiceSession.State;

/** Owns one non-focusable window. No Activity or dialog participates in a voice turn. */
public final class MicOverlayService extends Service {
    private static final int NOTIFICATION = 9003;
    private static final String CHANNEL = "k90_voice_session";
    private static final String IDLE = "轻触话筒说话 · 待机不收音";
    static volatile boolean running;
    static volatile String lastError = "";
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private SharedPreferences prefs;
    private MicButton button;
    private int maxX, maxY;
    private String key;
    private VoiceSession session;
    private NotificationManager manager;
    private boolean registered;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (session != null && Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) session.stop(true);
        }
    };

    private Notification notification(String message) {
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent hide = PendingIntent.getService(this, 105, new Intent(this, MicOverlayService.class)
                .setAction("hide"), flags);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("K90 悬浮话筒")
                .setContentText(message).setStyle(new Notification.BigTextStyle().bigText(message))
                .setOnlyAlertOnce(true).setShowWhen(false).setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "隐藏话筒", hide).build()).build();
    }

    private void status(State state, String message) {
        if (state == State.ERROR) lastError = message;
        else if (state == State.LISTENING) lastError = "";
        button.display(state, message);
        try { manager.notify(NOTIFICATION, notification(message)); }
        catch (RuntimeException ignored) { } // Icon and settings also work with notifications off.
    }

    private void reload() {
        if (session != null) session.close();
        session = null;
        try {
            VoiceProfile p = VoiceStore.load(this);
            p.validate();
            session = new VoiceSession(this, p, this::status);
            status(State.IDLE, IDLE);
        } catch (Exception e) {
            lastError = "语音配置不可用，请重新保存。";
            stopSelf();
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        manager = getSystemService(NotificationManager.class);
        try {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "悬浮话筒", NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null, null);
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
            // Manifest types microphone + mediaPlayback. Start from a visible, authorized screen.
            startForeground(NOTIFICATION, notification(IDLE));
        } catch (RuntimeException denied) {
            lastError = "请在应用前台授权录音并重新开启话筒。";
            stopSelf();
            return;
        }
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return; }
        wm = getSystemService(WindowManager.class);
        prefs = getSharedPreferences("mic_button", MODE_PRIVATE);
        int size = Math.round(48 * getResources().getDisplayMetrics().density);
        lp = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        restorePosition();
        button = new MicButton(this);
        button.setOnClickListener(v -> {
            KeyguardManager lock = getSystemService(KeyguardManager.class);
            if (session == null) return;
            if (lock != null && lock.isKeyguardLocked()) { session.stop(true); return; }
            session.tap();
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
                            stopSelf();
                        } else v.performClick();
                        return true;
                    default: return true;
                }
            }
        });
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(screen, filter);
            registered = true;
            wm.addView(button, lp);
            running = true;
        } catch (RuntimeException e) {
            lastError = "无法显示话筒，请检查悬浮窗权限。";
            stopSelf();
        }
    }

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
        if (!running || i == null || "hide".equals(i.getAction())) stopSelf();
        else reload();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        if (session != null) session.close();
        session = null;
        if (registered) unregisterReceiver(screen);
        if (wm != null && button != null) try { wm.removeView(button); } catch (RuntimeException ignored) { }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private static final class MicButton extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private State state = State.IDLE;
        private final Runnable reset = () -> display(State.IDLE, IDLE);

        MicButton(Context context) { super(context); }
        void display(State next, String message) {
            state = next;
            setContentDescription("K90 语音助手，" + message + "，拖动定位，长按隐藏");
            removeCallbacks(reset);
            if (next == State.ERROR) postDelayed(reset, 3000);
            invalidate();
        }
        @Override protected void onDetachedFromWindow() {
            removeCallbacks(reset);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth() / 48f, getHeight() / 48f);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xf2101b29);
            c.drawCircle(24, 24, 22, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(1.6f);
            int accent = state == State.LISTENING ? 0xffff786b : state == State.WAITING ? 0xff71bcff
                    : state == State.ERROR ? 0xffffbf64 : 0xff54e2bc;
            p.setColor(state == State.WAITING ? 0xff284763 : accent);
            c.drawCircle(24, 24, 21, p);
            long now = SystemClock.uptimeMillis();
            p.setColor(accent);
            if (state == State.WAITING) {
                p.setStrokeWidth(2.8f);
                c.drawArc(3, 3, 45, 45, (now % 1080) / 3f, 114, false, p);
                p.setStyle(Paint.Style.FILL);
                for (int i = -1; i <= 1; i++) c.drawCircle(24 + 7 * i, 24, 1.9f, p);
                postInvalidateDelayed(40);
            } else if (state == State.ERROR) {
                p.setStrokeWidth(3.6f);
                c.drawLine(24, 14, 24, 25, p);
                c.drawPoint(24, 32, p);
            } else if (state == State.SPEAKING) {
                p.setStrokeWidth(3);
                for (int i = -2; i <= 2; i++) {
                    float h = (11 - Math.abs(i) * 3) * (.67f + .33f * (float) Math.sin(now / 100.0 + i * 1.4));
                    c.drawLine(24 + 5 * i, 24 - h, 24 + 5 * i, 24 + h, p);
                }
                postInvalidateDelayed(60);
            } else {
                p.setStyle(Paint.Style.FILL);
                if (state == State.IDLE) p.setColor(0xffedf9ff);
                c.drawRoundRect(19, 10.5f, 29, 27.5f, 5, 5, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.4f);
                p.setColor(accent);
                c.drawArc(14.5f, 12.5f, 33.5f, 31.5f, 0, 180, false, p);
                c.drawLine(24, 32, 24, 36, p);
                c.drawLine(19.5f, 36, 28.5f, 36, p);
            }
            c.restore();
        }
    }
}
