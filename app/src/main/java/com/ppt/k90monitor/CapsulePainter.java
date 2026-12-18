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
    private final Paint tag = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        tag.setTypeface(medium);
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
            drawFrequency(canvas, data.frequency.value, layout.left.left, layout.left.width(),
                    layout.lensY, em, false);
            drawDetails(canvas, data, layout.right.left, layout.right.width(), layout.lensY, em);
        } else {
            // Landscape has a single text area on the inward side of the lens.
            Box area = layout.left != null ? layout.left : layout.right;
            float split = area.width() * .32f;
            float gap = area.width() * .045f;
            drawFrequency(canvas, data.frequency.value, area.left, split, layout.lensY, em, true);
            drawDetails(canvas, data, area.left + split + gap, area.width() - split - gap, layout.lensY, em);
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

    private void drawDetails(Canvas c, Readout data, float left, float width, float cy, float em) {
        int temps = data.temperatures.length, rates = data.rates.length;
        float cx = left + width / 2;
        if (temps + rates == 0) {
            centered(c, "—", cx, cy, number);
            return;
        }
        tag.setTextSize(em * .73f);
        unit.setTextSize(em * .67f);
        // Optional cooler occupies a fourth cell. Keep all four labels legible by
        // dropping the repeated degree marks only in that case.
        float degree = temps < 4 ? unit.measureText("°") : 0;
        float prefix = Math.max(tag.measureText("C"), tag.measureText("G")) + .055f * em;
        float gap = .26f * em;
        float tempCell = prefix + number.measureText("88") + degree;
        float tempWidth = temps * tempCell + Math.max(0, temps - 1) * gap;
        float arrowSpace = .58f * em, unitGap = .04f * em;
        float rateCell = arrowSpace + number.measureText("888") + unitGap + unit.measureText("M");
        float rateWidth = rates * rateCell + Math.max(0, rates - 1) * gap;
        float span = Math.max(tempWidth, rateWidth);
        float sx = Math.min(1, width / span);
        float sy = Math.min(1, sx / .89f);
        float offset = temps > 0 && rates > 0 ? .59f * em : 0;
        c.save();
        c.translate(cx, cy);
        c.scale(sx, sy);
        for (int i = 0; i < temps; i++) {
            Field field = data.temperatures[i];
            float x = -tempWidth / 2 + i * (tempCell + gap);
            tag.setColor(temperatureColor(field.label));
            float y = baseline(number, -offset);
            c.drawText(field.label, x, y, tag);
            float slot = tempCell - prefix - degree;
            fitted(c, field.value, x + prefix + slot / 2, y, slot, number);
            if (degree > 0) c.drawText(field.unit, x + tempCell - degree, y - .23f * em, unit);
        }
        // Two stable speed slots keep the top row and the other direction still.
        float cell = rates == 2 ? (span - gap) / 2 : rateCell;
        for (int i = 0; i < rates; i++) {
            Field field = data.rates[i];
            float center = rates == 2 ? (i - .5f) * (cell + gap) : 0;
            float fixed = arrowSpace + unitGap + unit.measureText(field.unit);
            float digits = Math.min(number.measureText(field.value), cell - fixed);
            float x = center - (digits + fixed) / 2;
            arrow(c, x, offset, em, field.label.equals("↓"));
            float start = x + arrowSpace;
            float y = baseline(number, offset);
            fitted(c, field.value, start + digits / 2, y, digits, number);
            c.drawText(field.unit, start + digits + unitGap, y, unit);
        }
        c.restore();
    }

    private int temperatureColor(String label) {
        switch (label) {
            case "C": return MINT;
            case "G": return SKY;
            case "B": return 0xFFFFCD86;
            default: return 0xFFCEB7FF;
        }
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
