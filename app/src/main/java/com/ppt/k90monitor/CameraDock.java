package com.ppt.k90monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.WindowMetrics;

import java.util.List;

/** Two small, independent windows. No window or touch target spans the camera gap. */
@android.annotation.TargetApi(30)
final class CameraDock implements DisplayManager.DisplayListener {
    private final DisplayManager displays;
    private final Display display;
    private final WindowManager windows;
    private final Pane first, second;
    private final Runnable changed;
    private CutoutLayout layout;
    private boolean closed;

    // Called on Android 11+ only. Use a display-wide window context: a small overlay's
    // own root insets may be empty or relative to its local origin.
    CameraDock(Context context, Handler handler, View.OnTouchListener touch, Runnable changed) {
        displays = context.getSystemService(DisplayManager.class);
        display = displays.getDisplay(Display.DEFAULT_DISPLAY);
        Context window = context.createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windows = window.getSystemService(WindowManager.class);
        first = new Pane(window, touch);
        second = new Pane(window, touch);
        this.changed = changed;
        refresh();
        displays.registerDisplayListener(this, handler);
    }

    void refresh() {
        layout = null;
        try {
            WindowMetrics metrics = windows.getCurrentWindowMetrics();
            Rect screen = metrics.getBounds();
            int w = screen.width(), h = screen.height();
            DisplayCutout cutout = display.getCutout();
            if (cutout == null) cutout = metrics.getWindowInsets().getDisplayCutout();
            List<Rect> holes = cutout == null ? java.util.Collections.emptyList() : cutout.getBoundingRects();
            CutoutLayout.Box hole;
            if (holes.size() == 1) {
                Rect r = holes.get(0);
                hole = new CutoutLayout.Box(r.left, r.top, r.right, r.bottom);
            } else if (holes.isEmpty() && OverlayMonitorService.IS_K90) {
                hole = CutoutLayout.estimateK90(w, h, display.getRotation());
            } else {
                return;
            }
            layout = CutoutLayout.fit(w, h, first.getResources().getDisplayMetrics().density, hole);
        } catch (RuntimeException ignored) {
            // Some ROMs briefly invalidate metrics during rotation. Keep the free overlay usable.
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
        if (layout == null && !closed && OverlayMonitorService.IS_K90) refresh();
        if (layout == null || closed) return false;
        String a = layout.portrait ? data.left : data.top;
        String b = layout.portrait ? data.right : data.bottom;
        if (a.isEmpty() && b.isEmpty()) a = "—";
        first.place(windows, layout.first, a);
        second.place(windows, layout.second, b);
        return true;
    }

    boolean near(float x, float y, int slop) {
        return layout != null && layout.near(x, y, slop);
    }

    void hide(boolean dragging) {
        // Keep the original touch target until UP/CANCEL when dragging out of the dock.
        first.hide(dragging);
        second.hide(dragging);
    }

    void close() {
        closed = true;
        displays.unregisterDisplayListener(this);
        first.remove(windows);
        second.remove(windows);
    }

    private static final class Pane extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final WindowManager.LayoutParams params;
        private String[] lines = {};
        private boolean added;

        Pane(Context context, OnTouchListener touch) {
            super(context);
            float density = getResources().getDisplayMetrics().density;
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xD91B1B1B);
            bg.setCornerRadius(10 * density);
            bg.setStroke(Math.max(1, Math.round(.75f * density)), 0x55FFFFFF);
            setBackground(bg);
            paint.setColor(Color.WHITE);
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setFontFeatureSettings("tnum");
            paint.setTextAlign(Paint.Align.CENTER);
            setOnTouchListener(touch);
            params = new WindowManager.LayoutParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.LEFT; // Physical coordinates, even in RTL.
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
            params.setFitInsetsTypes(0);
        }

        void place(WindowManager wm, CutoutLayout.Box box, String value) {
            if (value.isEmpty()) {
                hide(false);
                return;
            }
            if (!value.equals(getContentDescription())) {
                lines = value.split("\n");
                setContentDescription(value);
                invalidate();
            }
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

        void hide(boolean dragging) {
            if (dragging) setAlpha(0f);
            else setVisibility(GONE);
        }

        void remove(WindowManager wm) {
            if (added) {
                try { wm.removeView(this); } catch (IllegalArgumentException ignored) { }
                added = false;
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (lines.length == 0) return;
            float dp = getResources().getDisplayMetrics().density;
            float width = getWidth() - 8 * dp;
            float lineHeight = (getHeight() - 4 * dp) / lines.length;
            // Measure the actual glyphs, including the arrows and minus sign. Never wrap a rate.
            paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11,
                    getResources().getDisplayMetrics()));
            float size = paint.getTextSize() * Math.min(1, lineHeight / (paint.descent() - paint.ascent()));
            for (int i = 0; i < lines.length; i++) {
                paint.setTextSize(size);
                float measured = paint.measureText(lines[i]);
                if (measured > width) paint.setTextSize(size * width / measured);
                float y = 2 * dp + (i + .5f) * lineHeight - (paint.ascent() + paint.descent()) / 2;
                canvas.drawText(lines[i], getWidth() / 2f, y, paint);
            }
        }
    }
}
