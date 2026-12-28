package com.ppt.k90monitor;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import com.ppt.k90monitor.CutoutLayout.Box;
import com.ppt.k90monitor.CutoutLayout.Field;
import com.ppt.k90monitor.CutoutLayout.Readout;

/** The two arcs and the network arrows share a palette. No per-frame animation. */
final class CapsulePainter {
    private static final int MINT = 0xFF68E6C3;
    private static final int SKY = 0xFF80BEFF;
    private final Paint shape = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint number = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focus = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint caption = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unit = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect digitBounds = new Rect();
    private LinearGradient surface;
    private int lastTop = -1, lastBottom = -1;

    CapsulePainter() {
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        number.setTypeface(medium);
        number.setFontFeatureSettings("'tnum' 1");
        number.setColor(0xFFF6F9FE);
        focus.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        focus.setFontFeatureSettings("'tnum' 1");
        focus.setColor(0xFFF6F9FE);
        caption.setTypeface(medium);
        unit.setTypeface(medium);
        unit.setColor(0xFFB9C6D3);
        shape.setStrokeCap(Paint.Cap.ROUND);
    }

    private float numberSize(Box box, float textSize) {
        return Math.min(textSize, box.height() * .315f);
    }

    // Measure the ink of a stable digit, independent of changing values or row compression.
    int digitHeight(Box box, float textSize) {
        number.setTextSize(numberSize(box, textSize));
        number.getTextBounds("0", 0, 1, digitBounds);
        return digitBounds.height();
    }

    void draw(Canvas canvas, CutoutLayout layout, Readout data, float textSize) {
        Box box = layout.frame;
        canvas.save();
        canvas.translate(-box.left, -box.top);
        drawBody(canvas, layout);
        boolean portrait = layout.left != null && layout.right != null;
        float em = numberSize(box, textSize);
        number.setTextSize(em);
        if (portrait) {
            if (data.hasLeft()) drawLeft(canvas, data, layout.left.left, layout.left.width(), layout.lensY, em, false);
            if (data.hasRight()) drawRight(canvas, data, layout.right.left, layout.right.width(), layout.lensY, em);
        } else {
            Box area = layout.left != null ? layout.left : layout.right;
            boolean both = data.hasLeft() && data.hasRight();
            float gap = both ? area.width() * .04f : 0;
            float split = both ? area.width() * .34f : data.hasLeft() ? area.width() : 0;
            if (data.hasLeft()) drawLeft(canvas, data, area.left, split, layout.lensY, em, both);
            if (data.hasRight()) drawRight(canvas, data, area.left + split + gap, area.width() - split - gap, layout.lensY, em);
        }
        canvas.restore();
    }

    private void drawLeft(Canvas c, Readout data, float left, float width, float cy, float em, boolean narrow) {
        if (data.averageOnLeft()) drawRight(c, data.average, new Field[0], left, width, cy, em);
        else drawFrequency(c, data.frequency, left, width, cy, em, narrow);
    }

    private void drawBody(Canvas c, CutoutLayout layout) {
        Box b = layout.frame;
        float h = b.height(), x = layout.lensX, y = layout.lensY, r = layout.radius;
        if (lastTop != b.top || lastBottom != b.bottom) {
            lastTop = b.top;
            lastBottom = b.bottom;
            surface = new LinearGradient(0, b.top, 0, b.bottom, 0xF4121821, 0xFA040608, Shader.TileMode.CLAMP);
        }
        shape.setStyle(Paint.Style.FILL);
        shape.setColor(0xFFFFFFFF);
        shape.setShader(surface);
        c.drawRoundRect(b.left, b.top, b.right, b.bottom, h / 2, h / 2, shape);
        shape.setShader(null);
        shape.setColor(0xFF000000);
        c.drawCircle(x, y, r, shape);
        shape.setStyle(Paint.Style.STROKE);
        float line = Math.max(1, h * .013f);
        shape.setStrokeWidth(line);
        shape.setColor(0x25CDE8FF);
        c.drawRoundRect(b.left + line, b.top + line, b.right - line, b.bottom - line,
                h / 2 - line, h / 2 - line, shape);
        // A dark collar around the actual cutout leaves the center free of content.
        shape.setStrokeWidth(h * .084f);
        shape.setColor(0x1576CFE8);
        c.drawCircle(x, y, r, shape);
        shape.setStrokeWidth(h * .038f);
        shape.setColor(MINT);
        c.drawArc(x - r, y - r, x + r, y + r, 101, 158, false, shape);
        shape.setColor(SKY);
        c.drawArc(x - r, y - r, x + r, y + r, -79, 158, false, shape);
    }

    private void drawFrequency(Canvas c, String ghz, float left, float width,
                               float cy, float em, boolean narrow) {
        float cx = left + width / 2;
        if (ghz.isEmpty()) {
            centered(c, "—", cx, cy, number);
            return;
        }
        float size = em * (narrow ? 1.23f : 1.80f);
        focus.setTextSize(size);
        caption.setTextSize(size * (narrow ? .46f : .38f));
        // Size the block using the whole 0.00–9.99 range, never the current clock.
        float digits = focus.measureText("8.88");
        float label = Math.max(caption.measureText("CPU"), caption.measureText("GHz"));
        float gap = size * .105f;
        float block = narrow ? Math.max(digits, caption.measureText("CPU GHz")) : digits + gap + label;
        float scale = Math.min(1, width / block);
        c.save();
        c.translate(cx, cy);
        c.scale(scale, scale);
        if (narrow) {
            fitted(c, ghz, 0, baseline(focus, -.32f * size), digits, focus);
            caption.setColor(MINT);
            centered(c, "CPU GHz", 0, .53f * size, caption);
        } else {
            fitted(c, ghz, -(gap + label) / 2, baseline(focus, 0), digits, focus);
            float x = (digits + gap) / 2;
            caption.setColor(MINT);
            centered(c, "CPU", x, -.22f * size, caption);
            caption.setColor(0xFFB9C6D3);
            centered(c, "GHz", x, .22f * size, caption);
        }
        c.restore();
    }

    private void drawRight(Canvas c, Readout data, float left, float width, float cy, float em) {
        drawRight(c, data.averageOnLeft() ? null : data.average, data.rates, left, width, cy, em);
    }

    // Mirror the CPU block: one large temperature with a fixed column of two rates.
    // Measure stable slots so switching from 0B to 1023K cannot shift the temperature.
    private void drawRight(Canvas c, String average, Field[] rates, float left, float width, float cy, float em) {
        focus.setTextSize(1.80f * em);
        float small = em * (average == null ? 1f : .78f);
        number.setTextSize(small);
        unit.setTextSize(.78f * small);
        float tempWidth = average == null ? 0 : focus.measureText("88°");
        float gap = tempWidth > 0 && rates.length != 0 ? .16f * em : 0;
        float arrowSpace = .65f * small;
        float digits = number.measureText("888");
        float unitSpace = unit.measureText("M") + .06f * small;
        float stack = rates.length == 0 ? 0 : arrowSpace + digits + unitSpace;
        float span = tempWidth + gap + stack;
        if (span <= 0) return;
        float scale = Math.min(1, width / span);
        c.save();
        c.translate(left + width / 2, cy);
        c.scale(scale, scale);
        float x = -span / 2;
        if (average != null) {
            fitted(c, average, x + tempWidth / 2, baseline(focus, 0), tempWidth, focus);
            x += tempWidth + gap;
        }
        for (int i = 0; i < rates.length; i++) {
            Field field = rates[i];
            float dy = rates.length == 1 ? 0 : (i == 0 ? -.56f : .56f) * small;
            arrow(c, x, dy, small, field.down);
            float y = baseline(number, dy);
            float dw = Math.min(digits, number.measureText(field.value));
            float start = x + arrowSpace + (digits - dw) / 2;
            fitted(c, field.value, start + dw / 2, y, dw, number);
            c.drawText(field.unit, start + dw + .04f * small, y, unit);
        }
        c.restore();
    }

    private float baseline(Paint paint, float center) {
        return center - (paint.ascent() + paint.descent()) / 2;
    }

    private void centered(Canvas c, String text, float x, float y, Paint paint) {
        c.drawText(text, x - paint.measureText(text) / 2, baseline(paint, y), paint);
    }

    // Only long values contract horizontally. Both rows retain the same digit height.
    private void fitted(Canvas c, String text, float cx, float y, float width, Paint paint) {
        float measured = paint.measureText(text);
        if (measured <= 0 || width <= 0) return;
        c.save();
        c.translate(cx, y);
        c.scale(Math.min(1, width / measured), 1);
        c.drawText(text, -measured / 2, 0, paint);
        c.restore();
    }

    private void arrow(Canvas c, float x, float y, float em, boolean down) {
        float center = x + .24f * em, dir = down ? em : -em;
        shape.setStyle(Paint.Style.STROKE);
        shape.setStrokeWidth(.087f * em);
        shape.setColor(down ? MINT : SKY);
        c.drawLine(center, y - .32f * dir, center, y + .32f * dir, shape);
        c.drawLine(center - .19f * em, y + .12f * dir, center, y + .32f * dir, shape);
        c.drawLine(center + .19f * em, y + .12f * dir, center, y + .32f * dir, shape);
    }
}
