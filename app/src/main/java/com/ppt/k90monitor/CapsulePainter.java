package com.ppt.k90monitor;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import com.ppt.k90monitor.CutoutLayout.Box;
import com.ppt.k90monitor.CutoutLayout.Readout;

/** The two arcs and the network arrows share a palette. No per-frame animation. */
final class CapsulePainter {
    static final int AMBER = 0xFFFFC477;
    static final int LILAC = 0xFFC6B4FF;
    static final int MINT = 0xFF68E6C3;
    static final int SKY = 0xFF80BEFF;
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
        float cy = layout.lensY;
        if (portrait) {
            if (data.hasLeft()) drawSensors(canvas, data, layout.left.left, layout.left.width(), cy, em);
            if (data.hasRight()) drawPowerAndNet(canvas, data, layout.right.left, layout.right.width(), cy, em);
        } else {
            Box area = layout.left != null ? layout.left : layout.right;
            boolean both = data.hasLeft() && data.hasRight();
            float gap = both ? area.width() * .055f : 0;
            float width = both ? (area.width() - gap) / 2 : area.width();
            if (data.hasLeft()) drawSensors(canvas, data, area.left, width, cy, em);
            if (data.hasRight()) drawPowerAndNet(canvas, data, area.right - width, width, cy, em);
        }
        canvas.restore();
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

    private void drawSensors(Canvas c, Readout data, float x, float width, float cy, float em) {
        boolean both = data.frequency != null && data.temperature != null;
        float dy = both ? .61f * em : 0;
        float size = both ? em : em * 1.22f;
        if (data.frequency != null)
            metric(c, "CPU", data.frequency, "GHz", MINT, x, width, cy - dy, size);
        if (data.temperature != null)
            metric(c, data.tempLabel, data.temperature, "°C", AMBER, x, width, cy + dy, size);
    }

    private void drawPowerAndNet(Canvas c, Readout data, float x, float width, float cy, float em) {
        boolean net = data.down != null || data.up != null;
        float dy = net && data.power != null ? .61f * em : 0;
        if (data.power != null)
            metric(c, "PWR", data.power, "W", LILAC, x, width, cy - dy, net ? em : em * 1.22f);
        if (!net) return;
        boolean both = data.down != null && data.up != null;
        boolean showLabel = !both || width >= em * 4.65f;
        float rateSize = Math.min(em * .95f, width / (both ? showLabel ? 6.65f : 5.3f : 4.5f));
        caption.setColor(SKY);
        caption.setTextSize(.68f * rateSize);
        float prefix = caption.measureText("NET") + .24f * rateSize;
        // Keep both speeds legible even in the single-wing landscape layout.
        if (showLabel) {
            c.drawText("NET", x, baseline(caption, cy + dy), caption);
            x += prefix;
            width -= prefix;
        }
        float slot = both ? width * .49f : width;
        if (data.down != null) rate(c, data.down, true, x, slot, cy + dy, rateSize);
        if (data.up != null) rate(c, data.up, false, x + width - slot, slot, cy + dy, rateSize);
    }

    // Stable label and unit columns. Only the digits contract for long readings.
    private void metric(Canvas c, String name, String value, String suffix, int color,
                        float x, float width, float y, float em) {
        float size = Math.min(em, width / 4.95f);
        caption.setColor(color);
        caption.setTextSize(.66f * size);
        focus.setTextSize(size);
        unit.setTextSize(.67f * size);
        float end = x + width;
        c.drawText(name, x, baseline(caption, y), caption);
        x += caption.measureText(name) + .18f * size;
        if (!"—".equals(value)) {
            end -= unit.measureText(suffix);
            c.drawText(suffix, end, baseline(unit, y), unit);
            end -= .08f * size;
        }
        float digits = Math.min(end - x, focus.measureText(value));
        fitted(c, value, end - digits / 2, baseline(focus, y), digits, focus);
    }

    private void rate(Canvas c, String rate, boolean down, float x, float width, float y, float size) {
        arrow(c, x, y, size, down);
        float start = x + .62f * size;
        number.setTextSize(size);
        fitted(c, rate, (start + x + width) / 2, baseline(number, y), x + width - start, number);
    }

    private float baseline(Paint paint, float center) {
        return center - (paint.ascent() + paint.descent()) / 2;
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
