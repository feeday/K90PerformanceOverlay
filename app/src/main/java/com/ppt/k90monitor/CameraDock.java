package com.ppt.k90monitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

import java.util.List;

/** One tightly bounded overlay, aligned to the lens in all four rotations. */
@android.annotation.TargetApi(30)
final class CameraDock implements DisplayManager.DisplayListener, SharedPreferences.OnSharedPreferenceChangeListener {
    static final String KEY_TRIM = "k90_camera_trim_px";
    static final String KEY_LEFT_ONLY = "camera_readings_left_only";
    static final int MAX_TRIM = 48;
    static String trimKey() {
        return OverlayMonitorService.DEVICE == CutoutLayout.Device.K100_PRO_MAX ? "k100_camera_trim_px" : KEY_TRIM;
    }
    private final SharedPreferences prefs;
    private final DisplayManager displays;
    private final Display display;
    private final WindowManager windows;
    private final Capsule capsule;
    private final Runnable changed;
    private CutoutLayout layout;
    private boolean closed;

    // Called on Android 11+ only. Use a display-wide window context: a small overlay's
    // own root insets may be empty or relative to its local origin.
    CameraDock(Context context, Handler handler, View.OnTouchListener touch, Runnable changed) {
        prefs = context.getSharedPreferences(OverlayMonitorService.PREFS, Context.MODE_PRIVATE);
        displays = context.getSystemService(DisplayManager.class);
        display = displays.getDisplay(Display.DEFAULT_DISPLAY);
        Context window = context.createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windows = window.getSystemService(WindowManager.class);
        capsule = new Capsule(window, touch);
        this.changed = changed;
        refresh();
        displays.registerDisplayListener(this, handler);
        prefs.registerOnSharedPreferenceChangeListener(this);
    }

    void refresh() {
        layout = null;
        try {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            Rect screen = metrics.getBounds();
            int w = screen.width(), h = screen.height();
            float density = capsule.getResources().getDisplayMetrics().density;
            DisplayCutout physical = null;
            try { physical = display.getCutout(); } catch (RuntimeException ignored) { }
            layout = fromCutout(w, h, density, physical);
            if (layout == null) {
                layout = fromCutout(w, h, density, metrics.getWindowInsets().getDisplayCutout());
            }
            if (layout == null && OverlayMonitorService.CENTER_CAMERA) {
                int status = metrics.getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
                CutoutLayout.Box estimate = CutoutLayout.estimate(OverlayMonitorService.DEVICE, w, h,
                        display.getRotation(), status);
                layout = CutoutLayout.fit(w, h, density, estimate);
            }
            if (layout != null && OverlayMonitorService.CENTER_CAMERA) {
                int height = capsule.painter.digitHeight(layout.frame, capsule.textSize());
                layout = layout.aligned(OverlayMonitorService.DEVICE, w, h, height, prefs.getInt(trimKey(), 0));
            }
            if (layout != null && prefs.getBoolean(KEY_LEFT_ONLY, false)) layout = layout.leftOnly(w);
        } catch (RuntimeException ignored) {
            // Some ROMs briefly invalidate metrics during rotation. Keep the free overlay usable.
        }
    }

    static CutoutLayout fromCutout(int w, int h, float density, DisplayCutout cutout) {
        if (cutout == null) return null;
        List<Rect> holes = cutout.getBoundingRects();
        if (holes.size() != 1) return null;
        Rect safe = holes.get(0);
        Rect lens = safe;
        try { lens = lensBounds(cutout, safe); } catch (RuntimeException ignored) { }
        return CutoutLayout.fit(w, h, density, new CutoutLayout.Box(lens.left, lens.top, lens.right, lens.bottom));
    }

    private static Rect lensBounds(DisplayCutout cutout, Rect safe) {
        // For an edge-connected safe box the actual lens may be a smaller circle inside it.
        if (Build.VERSION.SDK_INT >= 31) {
            Path path = cutout.getCutoutPath();
            if (path != null && !path.isEmpty()) {
                RectF bounds = new RectF();
                path.computeBounds(bounds, true);
                Rect lens = new Rect();
                bounds.roundOut(lens);
                if (!lens.isEmpty() && safe.contains(lens)
                        && Math.abs(lens.width() - lens.height()) <= lens.width() / 5) return lens;
            }
        }
        return safe;
    }

    @Override public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
        if (!closed && (trimKey().equals(key) || KEY_LEFT_ONLY.equals(key))) {
            refresh();
            changed.run();
        }
    }

    @Override public void onDisplayChanged(int id) {
        // A left-to-right flip can keep both orientation and dimensions unchanged.
        if (!closed && id == display.getDisplayId()) {
            refresh();
            changed.run();
        }
    }

    @Override public void onDisplayAdded(int id) { }
    @Override public void onDisplayRemoved(int id) { }

    boolean show(CutoutLayout.Readout data) {
        // During rotation the display and window context may update in different frames.
        if (layout == null && !closed && OverlayMonitorService.CENTER_CAMERA) refresh();
        if (layout == null || closed) return false;
        capsule.place(windows, layout.forReadout(data), data);
        return true;
    }

    boolean near(float x, float y, int slop) {
        return layout != null && layout.near(x, y, slop);
    }

    void hide(boolean dragging) {
        // The original window must finish the gesture even when the free box takes over.
        if (dragging) capsule.setAlpha(0f);
        else capsule.setVisibility(View.GONE);
    }

    void close() {
        closed = true;
        prefs.unregisterOnSharedPreferenceChangeListener(this);
        displays.unregisterDisplayListener(this);
        capsule.remove(windows);
    }

    private static final class Capsule extends View {
        private final CapsulePainter painter = new CapsulePainter();
        private final WindowManager.LayoutParams params;
        private CutoutLayout layout;
        private CutoutLayout.Readout data;
        private boolean added;

        Capsule(Context context, OnTouchListener touch) {
            super(context);
            setOnTouchListener(touch);
            params = new WindowManager.LayoutParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.LEFT; // Physical coordinates, even in RTL.
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            params.setFitInsetsTypes(0);
        }

        void place(WindowManager wm, CutoutLayout geometry, CutoutLayout.Readout values) {
            if (geometry != layout || data == null || !values.top.equals(data.top)
                    || !values.bottom.equals(data.bottom)) {
                layout = geometry;
                data = values;
                setContentDescription(values.text());
                invalidate();
            }
            CutoutLayout.Box box = geometry.frame;
            setAlpha(1f);
            setVisibility(VISIBLE);
            if (added && params.x == box.left && params.y == box.top
                    && params.width == box.width() && params.height == box.height()) return;
            params.x = box.left;
            params.y = box.top;
            params.width = box.width();
            params.height = box.height();
            if (added) wm.updateViewLayout(this, params);
            else {
                wm.addView(this, params);
                added = true;
            }
        }

        void remove(WindowManager wm) {
            if (added) {
                try { wm.removeView(this); } catch (IllegalArgumentException ignored) { }
                added = false;
            }
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE && data != null) postInvalidateOnAnimation();
        }

        @Override protected void onDetachedFromWindow() {
            added = false;
            super.onDetachedFromWindow();
        }

        private float textSize() {
            return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 10.5f,
                    getResources().getDisplayMetrics());
        }

        @Override protected void onDraw(Canvas canvas) {
            if (layout == null || data == null) return;
            painter.draw(canvas, layout, data, textSize());
        }
    }
}
