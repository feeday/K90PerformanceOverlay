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
        float size = numberSize(box, textSize);
        number.setTextSize(size);
        tag.setTextSize(size * .78f);
        unit.setTextSize(size * .70f);
        if (data.top.isEmpty() && data.bottom.isEmpty()) {
            float y = layout.lensY - (number.ascent() + number.descent()) / 2;
            if (layout.left != null) empty(layout.left, canvas, y);
            if (layout.right != null) empty(layout.right, canvas, y);
        } else if (layout.left != null && layout.right != null) {
            // If all readings on one side are unavailable, distribute the two rows across the lens.
            if (data.splitByRow) {
                column(canvas, layout.left, data, 0, 3, 0, 0);
                column(canvas, layout.right, data, 0, 0, 0, 4);
            } else {
                column(canvas, layout.left, data, 0, 1, 0, 2);
                column(canvas, layout.right, data, 1, 3, 2, 4);
            }
        } else {
            column(canvas, layout.left != null ? layout.left : layout.right, data, 0, 3, 0, 4);
        }
        canvas.restore();
    }

    private void empty(Box box, Canvas c, float y) {
        c.drawText("—", (box.left + box.right - number.measureText("—")) / 2, y, number);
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

    private void column(Canvas c, Box b, Readout data, int fromTop, int toTop, int fromBottom, int toBottom) {
        float mid = (b.top + b.bottom) / 2f;
        float offset = b.height() * .194f;
        float upper = width(data.upper, fromTop, toTop);
        float lower = width(data.lower, fromBottom, toBottom);
        if (upper > 0) row(c, b, mid - (lower > 0 ? offset : 0), data.upper, fromTop, toTop, upper);
        if (lower > 0) row(c, b, mid + (upper > 0 ? offset : 0), data.lower, fromBottom, toBottom, lower);
    }

    private float width(Field[] fields, int start, int end) {
        float total = 0, em = number.getTextSize();
        for (int i = start; i < end; i++) {
            Field f = fields[i];
            if (f.value.isEmpty()) continue;
            if (total > 0) total += .45f * em;
            total += (f.isRate() ? .48f * em : tag.measureText(f.label)) + .13f * em;
            total += number.measureText(f.value) + unit.measureText(f.unit);
        }
        return total;
    }

    private void row(Canvas c, Box b, float y, Field[] fields, int start, int end, float width) {
        float em = number.getTextSize();
        // Keep the window and baselines still. Only a long row needs to contract.
        float scale = Math.min(1f, b.width() / width);
        c.save();
        c.translate((b.left + b.right) / 2f, y);
        c.scale(scale, Math.min(1f, scale / .91f));
        c.translate(-width / 2f, 0);
        float x = 0, baseline = -(number.ascent() + number.descent()) / 2;
        for (int i = start; i < end; i++) {
            Field f = fields[i];
            if (f.value.isEmpty()) continue;
            if (x > 0) x += .45f * em;
            if (f.isRate()) {
                arrow(c, x, em, f.label.equals("↓"));
                x += .48f * em;
            } else {
                tag.setColor(f.label.equals("C") || f.label.equals("G") ? SKY : MINT);
                c.drawText(f.label, x, baseline, tag);
                x += tag.measureText(f.label);
            }
            x += .13f * em;
            c.drawText(f.value, x, baseline, number);
            x += number.measureText(f.value);
            c.drawText(f.unit, x, baseline - (f.unit.equals("°") ? .22f * em : 0), unit);
            x += unit.measureText(f.unit);
        }
        c.restore();
    }

    private void arrow(Canvas c, float x, float em, boolean down) {
        float center = x + .24f * em, dir = down ? em : -em;
        shape.setStyle(Paint.Style.STROKE);
        shape.setStrokeWidth(.087f * em);
        shape.setColor(down ? MINT : SKY);
        c.drawLine(center, -.32f * dir, center, .32f * dir, shape);
        c.drawLine(center - .19f * em, .12f * dir, center, .32f * dir, shape);
        c.drawLine(center + .19f * em, .12f * dir, center, .32f * dir, shape);
    }
}
