package com.ppt.k90monitor;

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
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.EnumSet;
import java.util.Locale;

import static com.ppt.k90monitor.DisplayItem.*;

public class OverlayMonitorService extends Service {
    public static final String PREFS = "k90_monitor_prefs";
    public static final String KEY_MODE = "display_mode";
    static final String KEY_DOCK = "temperature_camera_dock";
    static final CutoutLayout.Device DEVICE = CutoutLayout.Device.identify(Build.MODEL, Build.DEVICE);
    static final boolean CENTER_CAMERA = DEVICE != CutoutLayout.Device.OTHER;
    public static final String MODE_TEMP = "temperature";
    public static final String MODE_FULL = "full";

    static final String MODE_PANEL = "dashboard";
    static final String EXPAND = "com.ppt.k90monitor.EXPAND";
    static final String KEY_ROOT = "dashboard_su";
    static final String KEY_ZOOM = "dashboard_zoom";

    // Accessed only by the main thread. The picker can inspect the exact scan
    // shown in the overlay, including any already-authorized Root readings.
    static CpuTemperature lastTemperatures;

    static String temperatureMode(SharedPreferences prefs) {
        return prefs.getString(CpuTemperature.KEY, CpuTemperature.defaultMode(DEVICE));
    }

    static String modeName(String mode) {
        return MODE_PANEL.equals(mode) ? "融合仪表" : MODE_TEMP.equals(mode) ? "温度模式" : "全部模式";
    }

    private static final int NOTIFICATION_ID = 9001;
    private static final String CHANNEL_ID = "k90_monitor";

    private WindowManager windowManager;
    private View overlay;
    private WindowManager.LayoutParams lp;
    private TextView text;
    private TextView ftpInfo;
    private LinearLayout footer;
    private TextView ftpToggle;
    private TextView close;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean destroyed;
    private boolean paused, renderPending;
    private static final class DeviceReader {
        final MetricReader metrics;
        final PanelReader panel = new PanelReader();
        DeviceReader(Context context) { metrics = new MetricReader(context); }
    }
    private final LiveSampler<DeviceReader, PanelReader.Frame> devices =
            new LiveSampler<>("device", () -> new DeviceReader(this), this::sampleReady);
    private final LiveSampler<MetricReader, MetricReader.Snapshot> temperatures =
            new LiveSampler<>("thermal", () -> new MetricReader(this), this::sampleReady);
    private final LiveSampler<NetworkDisplayReader, NetworkDisplayReader.State> network =
            new LiveSampler<>("network", () -> new NetworkDisplayReader(this), this::sampleReady);
    private final LiveSampler<RedMagicBridgeReader, RedMagicBridgeReader.State> cooler =
            new LiveSampler<>("cooler", () -> new RedMagicBridgeReader(this, false), this::sampleReady);
    private SharedPreferences prefs;
    private EnumSet<DisplayItem> visible;
    private CameraDock dock;
    private CutoutLayout.Readout compact;
    private boolean detached, draggingOut, dockFailed;

    private final PanelRoot panelRoot = new PanelRoot(SystemClock::elapsedRealtime);
    private final java.util.Map<String, String> processLabels = new java.util.HashMap<>();
    private final PanelProcesses panelProcesses = new PanelProcesses(SystemClock::elapsedRealtime, this::processLabel,
            android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK));
    private final PanelProcessActions processActions = new PanelProcessActions(this, this::canStopProcess);
    private PanelView panel;
    private PanelChat chat;
    private final SharedPreferences.OnSharedPreferenceChangeListener voiceListener = (settings, key) -> {
        if (!destroyed && chat != null && (key == null || VoiceStore.REVISION.equals(key))) chat.reset();
    };
    private final BroadcastReceiver screenState = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (destroyed) return;
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                pauseSamples();
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                restartSamples(true);
            }
        }
    };
    private PanelReader.Frame panelFrame;
    private RedMagicBridgeReader.State panelCooler;
    private NetworkDisplayReader.State panelNet;
    private String panelAccess;
    private boolean folded, panelDragging;
    private int oldFreeX, oldFreeY, panelWidth, panelHeight;
    private final SharedPreferences.OnSharedPreferenceChangeListener modeListener = (settings, key) -> {
        if (destroyed) return;
        String mode = displayMode(settings);
        if (KEY_MODE.equals(key) || DisplayItem.key(mode).equals(key)) {
            visible = DisplayItem.read(settings, mode);
            if (MODE_PANEL.equals(mode) && panelFrame != null) {
                if (!visible.contains(CHAT)) chat.hideInput();
                fitPanel();
            }
        }
        if (KEY_MODE.equals(key) && !MODE_PANEL.equals(displayMode(settings)) && chat != null) chat.reset();
        if (CpuTemperature.KEY.equals(key)) {
            temperatures.reset();
            lastTemperatures = null;
            if (!paused) requestTemperatures(SystemClock.elapsedRealtime(), MODE_PANEL.equals(mode));
        }
        if (KEY_ROOT.equals(key) || KEY_MODE.equals(key)) {
            restartSamples(false);
            configurePanelRoot();
        }
        if (DisplayItem.key(mode).equals(key)) requestRender();
        if (KEY_DOCK.equals(key) && MODE_TEMP.equals(mode) && compact != null) {
            resetDock();
            renderCompact();
        }
        if (KEY_ZOOM.equals(key) && panelFrame != null) fitPanel();
    };

    private boolean interactive() {
        android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
        return pm == null || pm.isInteractive();
    }

    private void configurePanelRoot() {
        panelRoot.configure(MODE_PANEL.equals(displayMode(prefs)) && interactive(), prefs.getBoolean(KEY_ROOT, false));
        configureProcesses();
    }

    private boolean canStopProcess() {
        return !destroyed && panel != null && panelFrame != null && panel.showingProcesses()
                && MODE_PANEL.equals(displayMode(prefs)) && !folded && !chat.editing() && interactive()
                && prefs.getBoolean(KEY_ROOT, false) && panelRoot.current(SystemClock.elapsedRealtime()) != null;
    }

    private void configureProcesses() {
        boolean active = !destroyed && panel != null && panelFrame != null
                && MODE_PANEL.equals(displayMode(prefs)) && !folded && !chat.editing()
                && visible.contains(CORES) && panel.showingProcesses() && interactive();
        boolean privileged = active && prefs.getBoolean(KEY_ROOT, false) && panelRoot.authorized();
        if (!privileged) processActions.dismiss();
        panelProcesses.configure(active, privileged);
        if (panel != null) panel.setProcesses(active ? panelProcesses.current(SystemClock.elapsedRealtime()) : null);
    }

    // Resolve installed application labels locally only; preserve the raw process name otherwise.
    private String processLabel(String pkg) {
        if (processLabels.containsKey(pkg)) return processLabels.get(pkg);
        String result = null;
        try {
            android.content.pm.PackageManager pm = getPackageManager();
            String label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            result = label.replaceAll("[\\p{Cntrl}\\p{Cf}]", "").trim();
            if (result.length() > 100) result = result.substring(0, 100);
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException ignored) { }
        if (processLabels.size() >= 1024) processLabels.clear();
        processLabels.put(pkg, result);
        return result;
    }

    static String displayMode(SharedPreferences prefs) {
        return prefs.getString(KEY_MODE, CENTER_CAMERA ? MODE_TEMP : MODE_FULL);
    }

    static boolean dockEnabled(SharedPreferences prefs) {
        return Build.VERSION.SDK_INT >= 30 && prefs.getBoolean(KEY_DOCK, CENTER_CAMERA);
    }

    private long lastFtpDownBytes;
    private long lastFtpUpBytes;
    private long lastFtpSampleMs;
    private double ftpDownBps;
    private double ftpUpBps;

    // The clock runs independently of the four I/O sources. It also expires old
    // values if a source stops completing requests altogether.
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (destroyed) return;
            if (!interactive()) {
                pauseSamples();
                handler.postDelayed(this, 2000);
                return;
            }
            if (paused) resumeDisplay();
            handler.postDelayed(this, 1000);
            long now = SystemClock.elapsedRealtime();
            String mode = displayMode(prefs);
            boolean dashboard = MODE_PANEL.equals(mode);
            if (dashboard) panelRoot.configure(true, prefs.getBoolean(KEY_ROOT, false));
            PanelRoot.Sample extra = dashboard ? panelRoot.current(now) : null;
            devices.request(now, reader -> dashboard ? reader.panel.read(reader.metrics, extra)
                    : new PanelReader.Frame(reader.metrics.read(MODE_TEMP.equals(mode))));
            requestTemperatures(now, dashboard);
            if (visible.contains(DOWN) || visible.contains(UP))
                network.request(now, NetworkDisplayReader::read);
            else network.reset();
            if (visible.contains(COOLER)) cooler.request(now, RedMagicBridgeReader::read);
            else cooler.reset();
            requestRender();
        }
    };

    private void requestTemperatures(long now, boolean dashboard) {
        PanelRoot.Sample extra = dashboard ? panelRoot.current(now) : null;
        temperatures.request(now, reader -> reader.readTemperatures(extra));
    }

    // Worker callbacks only ask the main thread to collect the current tasks.
    // Coalesce the usual near-simultaneous responses into a single redraw.
    private void sampleReady() {
        if (!destroyed) handler.post(this::requestRender);
    }

    private void requestRender() {
        if (destroyed || paused || renderPending) return;
        renderPending = true;
        handler.postDelayed(renderSamples, 60);
    }

    private final Runnable renderSamples = () -> {
        renderPending = false;
        if (destroyed || paused) return;
        long now = SystemClock.elapsedRealtime();
        PanelReader.Frame frame = devices.latest(now);
        if (frame == null) frame = new PanelReader.Frame(new MetricReader.Snapshot());
        frame.metrics.applyTemperatures(temperatures.latest(now));
        NetworkDisplayReader.State rates = network.latest(now);
        if (rates == null) rates = new NetworkDisplayReader.State();
        RedMagicBridgeReader.State fan = cooler.latest(now);
        if (fan == null) fan = new RedMagicBridgeReader.State();
        lastTemperatures = frame.metrics.cpuSensors;
        if (MODE_PANEL.equals(displayMode(prefs))) showPanel(frame, panelRoot.status(now), fan, rates);
        else updateMetrics(frame.metrics, fan, rates);
    };

    private void clearSamples() {
        handler.removeCallbacks(renderSamples);
        renderPending = false;
        lastTemperatures = null;
        devices.reset();
        temperatures.reset();
        network.reset();
        cooler.reset();
    }

    private void pauseSamples() {
        if (paused) return;
        paused = true;
        clearSamples();
        processActions.dismiss();
        if (chat != null) chat.reset();
        panelProcesses.configure(false, false);
        panelRoot.configure(false, prefs.getBoolean(KEY_ROOT, false));
    }

    private void resumeDisplay() {
        paused = false;
        // A ROM may have discarded the overlay surface or the last touch event.
        // Recreate the capsule without losing a deliberately detached position.
        panelDragging = draggingOut = dockFailed = false;
        if (dock != null) dock.close();
        dock = null;
    }

    private void restartSamples(boolean wake) {
        handler.removeCallbacks(tick);
        clearSamples();
        if (wake) resumeDisplay();
        handler.post(tick);
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        visible = DisplayItem.read(prefs, displayMode(prefs));
        createNotificationChannel();
        startForeground(NOTIFICATION_ID, buildNotification());
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "未获得悬浮窗权限", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        showOverlay();
        prefs.registerOnSharedPreferenceChangeListener(modeListener);
        VoiceStore.prefs(this).registerOnSharedPreferenceChangeListener(voiceListener);
        IntentFilter screens = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        screens.addAction(Intent.ACTION_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenState, screens, RECEIVER_NOT_EXPORTED);
        else registerReceiver(screenState, screens);
        configurePanelRoot();
        handler.post(tick);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "STOP".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && EXPAND.equals(intent.getAction())) {
            folded = false;
            fitPanel();
        } else if (overlay != null && startId > 1) {
            restartSamples(true);
        }
        return START_STICKY;
    }

    private void showOverlay() {
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(7), dp(10), dp(7));
        box.setGravity(Gravity.START);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xD91B1B1B);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), 0x55FFFFFF);
        box.setBackground(bg);

        panel = new PanelView(this);
        panel.setTableChanged(this::configureProcesses);
        panel.setRowAction(processActions::request);
        box.addView(panel, new LinearLayout.LayoutParams(-2, -2));
        chat = new PanelChat(this, this::focusChat);
        box.addView(chat, new LinearLayout.LayoutParams(-1, -2));
        text = new TextView(this);
        text.setText("正在读取…");
        text.setTextColor(Color.WHITE);
        text.setTextSize(12);
        text.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(0, 1.05f);
        box.addView(text, new LinearLayout.LayoutParams(-2, -2));

        ftpInfo = new TextView(this);
        ftpInfo.setTextColor(0xFFB8E1FF);
        ftpInfo.setTextSize(10);
        ftpInfo.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL);
        ftpInfo.setIncludeFontPadding(false);
        ftpInfo.setPadding(0, dp(5), 0, 0);
        ftpInfo.setVisibility(View.GONE);
        box.addView(ftpInfo, new LinearLayout.LayoutParams(-2, -2));

        footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0, dp(4), 0, 0);

        ftpToggle = new TextView(this);
        ftpToggle.setTextColor(0xFF8DD8FF);
        ftpToggle.setTextSize(10);
        ftpToggle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        ftpToggle.setPadding(0, dp(3), dp(14), dp(3));
        ftpToggle.setOnClickListener(v -> toggleFtp());
        footer.addView(ftpToggle, new LinearLayout.LayoutParams(-2, -2));

        close = new TextView(this);
        close.setText("长按关闭");
        close.setTextColor(0xFFAAAAAA);
        close.setTextSize(9);
        close.setPadding(dp(8), dp(3), 0, dp(3));
        close.setOnLongClickListener(v -> { stopSelf(); return true; });
        footer.addView(close, new LinearLayout.LayoutParams(-2, -2));
        box.addView(footer, new LinearLayout.LayoutParams(-2, -2));

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : 2002,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = dp(10);
        lp.y = dp(90);

        box.setOnTouchListener(new DragTouchListener());
        box.setOnClickListener(v -> {
            if (panelFrame == null) return;
            if (chat.editing()) { chat.finishEditing(); return; }
            folded = !folded;
            fitPanel();
        });
        box.setOnLongClickListener(v -> { stopSelf(); return true; });
        overlay = box;
        if (MODE_TEMP.equals(displayMode(prefs)) && dockEnabled(prefs)) box.setVisibility(View.GONE);
        windowManager.addView(overlay, lp);
        updateFtpUi();
    }

    private void focusChat(boolean editing) {
        if (destroyed) return;
        // Outside touches must still reach the game. Release keyboard focus as soon as editing ends.
        int outside = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        if (editing) {
            lp.flags = (lp.flags & ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) | outside;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        } else {
            lp.flags = (lp.flags & ~outside) | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED;
        }
        fitPanel();
    }

    private void updateMetrics(MetricReader.Snapshot s, RedMagicBridgeReader.State r, NetworkDisplayReader.State n) {
        if (text == null) return;
        if (panelFrame != null) leavePanel();
        String mode = displayMode(prefs);
        boolean hasLiveRedMagic = r.fileExists && !r.stale && r.fanRpm >= 0;

        if (MODE_TEMP.equals(mode)) {
            if (footer != null) footer.setVisibility(View.GONE);
            if (ftpInfo != null) ftpInfo.setVisibility(View.GONE);
            compact = readout(s, n, hasLiveRedMagic ? r.clampTempC : Float.NaN, visible);
            renderCompact();
            return;
        }

        if (compact != null) {
            compact = null;
            resetDock();
        }
        overlay.setVisibility(View.VISIBLE);
        overlay.setPadding(dp(10), dp(7), dp(10), dp(7));
        text.setTextSize(12);
        text.setMaxLines(Integer.MAX_VALUE);
        text.setMaxWidth(Integer.MAX_VALUE);
        footer.setVisibility(visible.contains(FTP) ? View.VISIBLE : View.GONE);
        updateFtpUi();
        StringBuilder out = new StringBuilder();
        addLine(out, "CPU", visible.contains(LOAD) ? pct(s.cpuUsage) : null,
                visible.contains(CLOCK) ? freq(s.cpuFreqMHz) : null,
                visible.contains(CPU_TEMP) ? temp(s.cpuTempC) : null);
        addLine(out, "", visible.contains(GPU_TEMP) ? "GPU " + temp(s.gpuTempC) : null,
                visible.contains(BAT_TEMP) ? "BAT " + temp(s.batteryTempC) : null);
        if (visible.contains(MEMORY)) addLine(out, "RAM", gb(s.memUsedBytes) + " / " + gb(s.memTotalBytes), pct(s.memUsage));
        if (visible.contains(DDR)) addLine(out, "DDR", temp(s.ddrC));
        if (visible.contains(POWER)) addLine(out, "PWR", PanelView.watts(s));
        addLine(out, "NET", visible.contains(DOWN) ? "↓" + speed(n.downBytesPerSec) : null,
                visible.contains(UP) ? "↑" + speed(n.upBytesPerSec) : null);
        if (hasLiveRedMagic && visible.contains(COOLER)) {
            addLine(out, "REDMAGIC", temp(r.clampTempC));
            addLine(out, "FAN", rpm(r.fanRpm), "PWR " + RedMagicBridgeReader.formatPower(r.powerW));
        }
        text.setText(out.toString());
        overlay.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int x = lp.x, y = lp.y;
        clampFreePosition(screenWidthPx());
        if (x != lp.x || y != lp.y) updateWindow();
    }

    private static void addLine(StringBuilder out, String title, String... values) {
        boolean first = true;
        for (String value : values) {
            if (value == null) continue;
            if (first) {
                if (out.length() > 0) out.append('\n');
                if (!title.isEmpty()) out.append(title).append(' ');
                first = false;
            } else out.append("  ");
            out.append(value);
        }
    }

    static CutoutLayout.Readout readout(MetricReader.Snapshot s, NetworkDisplayReader.State n, float cooler,
                                        EnumSet<DisplayItem> items) {
        String frequency = !items.contains(CLOCK) ? null : Float.isFinite(s.cpuFreqMHz) && s.cpuFreqMHz > 0
                ? String.format(Locale.US, "%.2f", s.cpuFreqMHz / 1000f) : "—";
        DisplayItem source = temperatureSource(items);
        String label = null, temperature = null;
        if (source != null) {
            float value;
            switch (source) {
                case GPU_TEMP -> { label = "GPU"; value = s.gpuTempC; }
                case BAT_TEMP -> { label = "BAT"; value = s.batteryTempC; }
                case DDR -> { label = "DDR"; value = s.ddrC; }
                default -> { label = "TEMP"; value = s.cpuTempC; }
            }
            temperature = Float.isFinite(value) ? String.format(Locale.US, "%.1f", value) : "—";
        }
        return new CutoutLayout.Readout(frequency, label, temperature,
                items.contains(POWER) ? s.powerText() : null,
                items.contains(DOWN) ? compactSpeed(n.downBytesPerSec) : null,
                items.contains(UP) ? compactSpeed(n.upBytesPerSec) : null,
                items.contains(COOLER) && Float.isFinite(cooler) ? Integer.toString(Math.round(cooler)) : null);
    }

    private void showPanel(PanelReader.Frame frame, String access, RedMagicBridgeReader.State cooler,
                           NetworkDisplayReader.State network) {
        if (compact != null) {
            compact = null;
            resetDock();
        }
        if (panelFrame == null) {
            oldFreeX = lp.x;
            oldFreeY = lp.y;
            lp.flags &= ~WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
            ((GradientDrawable) overlay.getBackground()).setColor(0xed101b29);
            overlay.setPadding(0, 0, 0, 0);
            overlay.setVisibility(View.VISIBLE);
            text.setVisibility(View.GONE);
            panel.setVisibility(View.VISIBLE);
            ((LinearLayout) overlay).setGravity(Gravity.CENTER_HORIZONTAL);
            ftpInfo.setPadding(dp(10), dp(3), dp(4), dp(2));
            close.setText("轻触收起 · 长按关闭");
            close.setMaxLines(1);
            close.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            close.setAutoSizeTextTypeUniformWithConfiguration(7, 9, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            close.setLayoutParams(new LinearLayout.LayoutParams(0, dp(22), 1));
            footer.getLayoutParams().width = -1;
        }
        panelFrame = frame;
        panelAccess = access;
        panelNet = network;
        panelCooler = cooler.fileExists && !cooler.stale && cooler.fanRpm >= 0 ? cooler : null;
        updateFtpUi();
        fitPanel();
    }

    private void leavePanel() {
        processActions.dismiss();
        panelProcesses.configure(false, false);
        chat.reset();
        chat.setVisibility(View.GONE);
        panelFrame = null;
        panelCooler = null;
        panelNet = null;
        panelDragging = folded = false;
        lp.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
        ((LinearLayout) overlay).setGravity(Gravity.START);
        lp.x = oldFreeX;
        lp.y = oldFreeY;
        ((GradientDrawable) overlay.getBackground()).setColor(0xD91B1B1B);
        panel.setVisibility(View.GONE);
        text.setVisibility(View.VISIBLE);
        footer.setPadding(0, dp(4), 0, 0);
        ftpInfo.setPadding(0, dp(5), 0, 0);
        ftpInfo.setMaxWidth(Integer.MAX_VALUE);
        close.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE);
        ftpToggle.setTextSize(10);
        close.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        close.setTextSize(9);
        close.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        footer.getLayoutParams().width = -2;
        close.setText("长按关闭");
        updateWindow();
    }

    private void fitPanel() {
        if (destroyed || panelFrame == null) return;
        panelWidth = getResources().getDisplayMetrics().widthPixels;
        panelHeight = getResources().getDisplayMetrics().heightPixels;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                android.view.WindowMetrics metrics = windowManager.getCurrentWindowMetrics();
                android.graphics.Insets safe = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                panelWidth = metrics.getBounds().width() - safe.left - safe.right;
                panelHeight = metrics.getBounds().height() - safe.top - safe.bottom;
            } catch (RuntimeException ignored) { }
        }
        // Temporarily use the compact rings above the keyboard, without changing the saved fold or position.
        boolean typing = chat.editing();
        boolean compactPanel = folded || typing;
        chat.setVisibility(visible.contains(CHAT) ? View.VISIBLE : View.GONE);
        boolean showFtp = !compactPanel && visible.contains(FTP);
        footer.setVisibility(showFtp ? View.VISIBLE : View.GONE);
        ftpInfo.setVisibility(showFtp && FtpServerService.isRunning() ? View.VISIBLE : View.GONE);
        int zoom = prefs.getInt(KEY_ZOOM, 90);
        int width = Math.max(1, Math.min(panelWidth - dp(6), dp(PanelView.WIDTH) * zoom / 100));
        measurePanel(width, compactPanel, zoom);
        // In landscape the height limit can shrink the drawing surface further.
        // Refit the input and footer to its actual width, keeping a usable tap area.
        int fitted = Math.max(dp(116), panel.getMeasuredWidth());
        if (fitted + 1 < width) measurePanel(fitted, compactPanel, zoom);
        configureProcesses();
        if (!panelDragging) {
            String key = panelPositionKey();
            lp.x = Math.round(prefs.getFloat(key + "x", .96f) * (panelWidth - overlay.getMeasuredWidth()));
            lp.y = Math.round(prefs.getFloat(key + "y", .16f) * (panelHeight - overlay.getMeasuredHeight()));
            if (typing) lp.y = Math.min(lp.y, dp(6));
        }
        clampPanel();
        updateWindow();
    }

    private void measurePanel(int width, boolean compactPanel, int zoom) {
        int edge = Math.round(width * (float) PanelView.EDGE / PanelView.WIDTH);
        footer.setPadding(edge, 0, edge, dp(2));
        ftpToggle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(dp(8), Math.min(dp(10), width * .05f)));
        lp.width = width;
        if (visible.contains(CHAT)) chat.fit(compactPanel, width);
        ftpInfo.setMaxWidth(width);
        int exact = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
        int height = panelHeight - dp(6);
        for (View part : new View[]{chat, footer, ftpInfo}) {
            if (part.getVisibility() == View.GONE) continue;
            part.measure(exact, View.MeasureSpec.UNSPECIFIED);
            height -= part.getMeasuredHeight();
        }
        panel.update(panelFrame, panelCooler, panelNet, panelAccess, compactPanel, zoom, width, Math.max(1, height), visible);
        overlay.measure(exact, View.MeasureSpec.UNSPECIFIED);
    }

    private String panelPositionKey() { return panelWidth > panelHeight ? "panel_land_" : "panel_port_"; }

    private void savePanelPosition() {
        String key = panelPositionKey();
        prefs.edit().putFloat(key + "x", lp.x / (float) Math.max(1, panelWidth - overlay.getMeasuredWidth()))
                .putFloat(key + "y", lp.y / (float) Math.max(1, panelHeight - overlay.getMeasuredHeight())).apply();
    }

    private void clampPanel() {
        lp.x = Math.max(0, Math.min(lp.x, panelWidth - overlay.getMeasuredWidth()));
        lp.y = Math.max(0, Math.min(lp.y, panelHeight - overlay.getMeasuredHeight()));
    }

    private void updateWindow() {
        try { windowManager.updateViewLayout(overlay, lp); } catch (RuntimeException ignored) { }
    }

    private void toggleFtp() {
        if (FtpServerService.isRunning()) {
            try {
                stopService(new Intent(this, FtpServerService.class));
                Toast.makeText(this, "FTP 已停止", Toast.LENGTH_SHORT).show();
            } catch (Throwable e) {
                Toast.makeText(this, "停止 FTP 失败", Toast.LENGTH_LONG).show();
            }
            handler.postDelayed(this::updateFtpUi, 350);
            return;
        }

        int port = prefs.getInt("ftp_port", 2121);
        if (port < 1024 || port > 65535) port = 2121;
        String user = prefs.getString("ftp_user", "k90");
        String pass = prefs.getString("ftp_pass", "123456");
        if (user == null || user.trim().isEmpty()) user = "k90";
        if (pass == null || pass.isEmpty()) pass = "123456";

        Intent start = new Intent(this, FtpServerService.class);
        start.putExtra(FtpServerService.EXTRA_PORT, port);
        start.putExtra(FtpServerService.EXTRA_USER, user);
        start.putExtra(FtpServerService.EXTRA_PASS, pass);
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(start); else startService(start);
            Toast.makeText(this, "FTP 正在启动", Toast.LENGTH_SHORT).show();
            resetFtpRateSample();
            handler.postDelayed(this::updateFtpUi, 500);
        } catch (Throwable e) {
            Toast.makeText(this, "系统限制后台启动 FTP，请先打开主应用启动一次", Toast.LENGTH_LONG).show();
            updateFtpUi();
        }
    }

    private void updateFtpUi() {
        if (ftpToggle == null) return;
        if (FtpServerService.isRunning()) {
            ftpToggle.setText("FTP:开");
            ftpToggle.setTextColor(0xFF74E59A);
            updateFtpRates();
            if (ftpInfo != null) {
                int port = FtpServerService.getRunningPort();
                String addr = "ftp://" + FtpServerService.getLanIp() + ":" + port;
                ftpInfo.setText(addr + "\n连接 " + FtpServerService.getActiveConnections()
                        + "  ↓" + speed(ftpDownBps) + "  ↑" + speed(ftpUpBps));
                boolean show = visible.contains(FTP) && (panelFrame == null || (!folded && !chat.editing()));
                ftpInfo.setVisibility(show ? View.VISIBLE : View.GONE);
            }
        } else {
            ftpToggle.setText("FTP:关");
            ftpToggle.setTextColor(0xFF8DD8FF);
            if (ftpInfo != null) ftpInfo.setVisibility(View.GONE);
            resetFtpRateSample();
        }
    }

    private void updateFtpRates() {
        long now = SystemClock.elapsedRealtime();
        long down = FtpServerService.getDownloadedBytes();
        long up = FtpServerService.getUploadedBytes();
        if (lastFtpSampleMs > 0 && now > lastFtpSampleMs) {
            double seconds = (now - lastFtpSampleMs) / 1000.0;
            ftpDownBps = Math.max(0d, (down - lastFtpDownBytes) / seconds);
            ftpUpBps = Math.max(0d, (up - lastFtpUpBytes) / seconds);
        } else {
            ftpDownBps = 0d;
            ftpUpBps = 0d;
        }
        lastFtpDownBytes = down;
        lastFtpUpBytes = up;
        lastFtpSampleMs = now;
    }

    private void resetFtpRateSample() {
        lastFtpDownBytes = FtpServerService.getDownloadedBytes();
        lastFtpUpBytes = FtpServerService.getUploadedBytes();
        lastFtpSampleMs = 0L;
        ftpDownBps = 0d;
        ftpUpBps = 0d;
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (panelFrame != null) {
            panelDragging = false;
            fitPanel();
        }
        if (compact != null) {
            dockFailed = false;
            if (dock != null) dock.refresh();
            renderCompact();
        }
    }

    private void resetDock() {
        if (dock != null) dock.close();
        dock = null;
        detached = draggingOut = dockFailed = false;
    }

    private void renderCompact() {
        if (destroyed || paused || compact == null) return;
        if (draggingOut) {
            // The dock is transparent during a drag. Keep its visible replacement live,
            // even if the window manager never delivers the final UP/CANCEL.
            showFreeCompact();
            return;
        }
        if (Build.VERSION.SDK_INT < 30 || !dockEnabled(prefs)) {
            resetDock();
        } else if (!dockFailed) {
            try {
                if (dock == null) dock = new CameraDock(this, handler, new DragTouchListener(), this::renderCompact);
                if (!detached && dock.show(compact)) {
                    overlay.setVisibility(View.GONE);
                    return;
                }
                dock.hide(false);
            } catch (RuntimeException e) {
                resetDock();
                dockFailed = true;
                android.util.Log.w("K90Monitor", "Cannot attach camera overlay, using free window", e);
            }
        }
        showFreeCompact();
    }

    private int screenWidthPx() {
        if (Build.VERSION.SDK_INT >= 30 && windowManager != null) {
            try { return windowManager.getCurrentWindowMetrics().getBounds().width(); }
            catch (RuntimeException ignored) { }
        }
        return getResources().getDisplayMetrics().widthPixels;
    }

    /** Fixed semantic rows. Only populated fields take up space. */
    private void showFreeCompact() {
        overlay.setVisibility(View.VISIBLE);
        overlay.setPadding(dp(5), dp(3), dp(5), dp(3));
        text.setTextSize(11);
        text.setMaxLines(2);
        int screen = screenWidthPx();
        int budget = Math.max(1, Math.min(dp(235), screen - dp(16)));
        String line1 = compact.top, line2 = compact.bottom;
        String content = compact.text();
        float widest = Math.max(text.getPaint().measureText(line1), text.getPaint().measureText(line2));
        if (widest > budget) {
            text.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, text.getTextSize() * budget / (widest + 1));
        }
        text.setMaxWidth(budget + 2);
        SpannableString styled = new SpannableString(content);
        highlight(styled, "CPU", CapsulePainter.MINT);
        highlight(styled, compact.tempLabel, CapsulePainter.AMBER);
        highlight(styled, "PWR", CapsulePainter.LILAC);
        highlight(styled, "NET", CapsulePainter.SKY);
        highlight(styled, "↓", CapsulePainter.MINT);
        highlight(styled, "↑", CapsulePainter.SKY);
        text.setText(styled);
        overlay.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int oldX = lp.x, oldY = lp.y;
        clampFreePosition(screen);
        if (oldX != lp.x || oldY != lp.y) {
            try { windowManager.updateViewLayout(overlay, lp); } catch (RuntimeException ignored) { }
        }
    }

    private static void highlight(SpannableString text, String label, int color) {
        if (label == null) return;
        int at = text.toString().indexOf(label);
        if (at >= 0) text.setSpan(new ForegroundColorSpan(color), at, at + label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void clampFreePosition(int screenWidth) {
        lp.x = Math.max(0, Math.min(lp.x, screenWidth - overlay.getMeasuredWidth()));
        lp.y = Math.max(0, Math.min(lp.y,
                getResources().getDisplayMetrics().heightPixels - overlay.getMeasuredHeight()));
    }

    // Short B/s, KiB/s, MiB/s and GiB/s labels for the compact window.
    private static String compactSpeed(double bps) {
        if (!Double.isFinite(bps) || bps < 0) return "—";
        String[] units = {"B", "K", "M", "G"};
        int unit = 0;
        while (bps >= 1024 && unit < units.length - 1) { bps /= 1024; unit++; }
        if (unit > 0 && bps < 10) return String.format(Locale.US, "%.1f%s", bps, units[unit]);
        return String.format(Locale.US, "%.0f%s", bps, units[unit]);
    }

    private String pct(float v) { return Float.isNaN(v) ? "N/A" : String.format(Locale.US, "%5.1f%%", v); }
    private String freq(float mhz) { if (Float.isNaN(mhz)) return "N/A"; return mhz >= 1000f ? String.format(Locale.US, "%4.2fGHz", mhz / 1000f) : String.format(Locale.US, "%4.0fMHz", mhz); }
    private String temp(float c) { return Float.isNaN(c) ? "--" : String.format(Locale.US, "%4.1f°C", c); }
    private String gb(long bytes) { return bytes <= 0 ? "N/A" : String.format(Locale.US, "%.1fG", bytes / 1073741824.0); }
    private String rpm(int v) { return v < 0 ? "---- RPM" : String.format(Locale.US, "%4d RPM", v); }
    private String speed(double bytesPerSec) {
        if (Double.isNaN(bytesPerSec)) return "--";
        if (bytesPerSec >= 1024 * 1024) return String.format(Locale.US, "%.1fMB/s", bytesPerSec / (1024.0 * 1024.0));
        if (bytesPerSec >= 1024) return String.format(Locale.US, "%.0fKB/s", bytesPerSec / 1024.0);
        return String.format(Locale.US, "%.0fB/s", bytesPerSec);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "性能悬浮监控", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("K90 系统性能监控；红魔散热器遥测可选显示");
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, OverlayMonitorService.class);
        stop.setAction("STOP");
        PendingIntent stopPi = PendingIntent.getService(this, 2, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        return b.setContentTitle(getString(R.string.monitor_name))
                .setContentText("温度模式 / 全部模式 / 融合仪表")
                .setSmallIcon(R.drawable.ic_monitor_notification)
                .setContentIntent(content)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "停止", stopPi).build())
                .build();
    }

    @Override public void onDestroy() {
        destroyed = true;
        lastTemperatures = null;
        prefs.unregisterOnSharedPreferenceChangeListener(modeListener);
        VoiceStore.prefs(this).unregisterOnSharedPreferenceChangeListener(voiceListener);
        if (chat != null) {
            unregisterReceiver(screenState);
            chat.reset();
        }
        panelRoot.close();
        processActions.close();
        panelProcesses.close();
        resetDock();
        devices.close();
        temperatures.close();
        network.close();
        cooler.close();
        handler.removeCallbacksAndMessages(null);
        if (windowManager != null && overlay != null) {
            try { windowManager.removeView(overlay); } catch (Throwable ignored) { }
        }
        overlay = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private class DragTouchListener implements View.OnTouchListener {
        float downRawX, downRawY;
        int downX, downY;
        boolean moved;

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (destroyed || (v != overlay && dock == null)) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_OUTSIDE:
                    chat.finishEditing();
                    return true;
                case MotionEvent.ACTION_DOWN:
                    downRawX = e.getRawX(); downRawY = e.getRawY();
                    downX = lp.x; downY = lp.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downRawX, dy = e.getRawY() - downRawY;
                    if (!moved && Math.abs(dx) <= dp(3) && Math.abs(dy) <= dp(3)) return true;
                    if (!moved && v != overlay) {
                        draggingOut = true;
                        dock.hide(true);
                        showFreeCompact();
                        downX = Math.round(downRawX) - overlay.getMeasuredWidth() / 2;
                        downY = Math.round(downRawY) - overlay.getMeasuredHeight() / 2;
                    }
                    moved = true;
                    lp.x = downX + Math.round(dx); lp.y = downY + Math.round(dy);
                    if (compact != null) clampFreePosition(screenWidthPx());
                    if (panelFrame != null) {
                        panelDragging = true;
                        clampPanel();
                    }
                    updateWindow();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved && e.getEventTime() - e.getDownTime() >= 650) stopSelf();
                    else if (!moved && panelFrame != null && v == overlay) v.performClick();
                    if (panelDragging) {
                        panelDragging = false;
                        if (!chat.editing()) savePanelPosition();
                    }
                    if (moved && dock != null) {
                        draggingOut = false;
                        detached = !dock.near(e.getRawX(), e.getRawY(), dp(10));
                        renderCompact();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    panelDragging = false;
                    if (draggingOut) {
                        draggingOut = false;
                        renderCompact();
                    }
                    return true;
                default: return true;
            }
        }
    }
}
