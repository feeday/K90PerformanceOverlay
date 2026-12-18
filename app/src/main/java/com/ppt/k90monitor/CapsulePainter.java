package com.ppt.k90monitor;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;

import com.ppt.k90monitor.CutoutLayout.Box;
import com.ppt.k90monitor.CutoutLayout.Column;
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
    // All dimensions below are measured at the same reference size, before the common fit.
    private boolean expandedRates;
    private float em, labelSlot, freqWidth, chipWidth, coolerWidth, rateWidth, rateDigits, gap;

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
        boolean portrait = layout.left != null && layout.right != null;
        measureGrid(numberSize(box, textSize), portrait && data.cooler.value.isEmpty());
        float hardware = pairWidth(data.frequencyBattery.empty() ? 0 : freqWidth,
                data.chip.empty() ? 0 : chipWidth);
        float traffic = pairWidth(data.cooler.value.isEmpty() ? 0 : coolerWidth,
                data.rates.empty() ? 0 : rateWidth);
        Box area = layout.left != null ? layout.left : layout.right;
        float scale = 1;
        if (portrait) {
            if (hardware > 0) scale = Math.min(scale, layout.left.width() / hardware);
            if (traffic > 0) scale = Math.min(scale, layout.right.width() / traffic);
        } else if (hardware + traffic > 0) {
            scale = Math.min(scale, area.width() / pairWidth(hardware, traffic));
        }
        if (hardware + traffic == 0) {
            float y = baseline(layout.lensY);
            empty(area, canvas, y);
            if (portrait) empty(layout.right, canvas, y);
        } else if (portrait) {
            drawGroup(canvas, layout.left, data, hardware, 0, scale);
            drawGroup(canvas, layout.right, data, 0, traffic, scale);
        } else {
            drawGroup(canvas, area, data, hardware, traffic, scale);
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

    // Reserve representative widths once. A rate changing from 0B to 1023B must not
    // move an arrow, the unit column, a temperature label, or the camera calibration.
    private void measureGrid(float size, boolean expandedRates) {
        number.setTextSize(size);
        if (em == size && this.expandedRates == expandedRates) return;
        this.expandedRates = expandedRates;
        em = size;
        tag.setTextSize(em * .78f);
        unit.setTextSize(em * .70f);
        gap = em * .36f;
        labelSlot = Math.max(tag.measureText("B"), tag.measureText("G")) + .11f * em;
        freqWidth = labelSlot + number.measureText("8.88") + unit.measureText("G");
        chipWidth = labelSlot + number.measureText("88") + unit.measureText("°") + .08f * em;
        coolerWidth = number.measureText("-88") + unit.measureText("°");
        rateDigits = number.measureText("888") + .08f * em;
        rateWidth = .66f * em + rateDigits + .06f * em + unit.measureText(expandedRates ? "MB/s" : "M");
    }

    private float pairWidth(float a, float b) {
        return a + b + (a > 0 && b > 0 ? gap : 0);
    }

    private void drawGroup(Canvas c, Box box, Readout d, float hardware, float traffic, float sx) {
        if (hardware + traffic == 0) return;
        // A single available row can use the middle of its side. Otherwise all
        // columns share the same two baselines, including when a sensor is missing.
        boolean cooler = traffic > 0 && !d.cooler.value.isEmpty();
        boolean top = cooler || (hardware > 0 && (!d.frequencyBattery.top.value.isEmpty()
                || !d.chip.top.value.isEmpty())) || (traffic > 0 && !d.rates.top.value.isEmpty());
        boolean bottom = cooler || (hardware > 0 && (!d.frequencyBattery.bottom.value.isEmpty()
                || !d.chip.bottom.value.isEmpty())) || (traffic > 0 && !d.rates.bottom.value.isEmpty());
        float sy = Math.min(1, sx / .93f);
        float offset = top && bottom ? box.height() * .194f / sy : 0;
        c.save();
        c.translate((box.left + box.right) / 2f, (box.top + box.bottom) / 2f);
        c.scale(sx, sy);
        float x = -pairWidth(hardware, traffic) / 2f;
        if (hardware > 0) {
            if (!d.frequencyBattery.empty()) {
                column(c, d.frequencyBattery, x, freqWidth, offset, MINT);
                x += freqWidth + gap;
            }
            if (!d.chip.empty()) {
                column(c, d.chip, x, chipWidth, offset, SKY);
                x += chipWidth + gap;
            }
        }
        if (traffic > 0) {
            if (cooler) {
                tag.setColor(MINT);
                String label = d.cooler.label;
                c.drawText(label, x + (coolerWidth - tag.measureText(label)) / 2, baseline(-offset), tag);
                value(c, d.cooler.value, d.cooler.unit, x, baseline(offset), coolerWidth, true);
                x += coolerWidth + gap;
            }
            column(c, d.rates, x, rateWidth, offset, SKY);
        }
        c.restore();
    }

    private float baseline(float y) {
        return y - (number.ascent() + number.descent()) / 2;
    }

    private void column(Canvas c, Column col, float x, float width, float offset, int color) {
        tag.setColor(color);
        cell(c, col.top, x, -offset, width);
        cell(c, col.bottom, x, offset, width);
    }

    private void cell(Canvas c, Field field, float x, float y, float width) {
        if (field.value.isEmpty()) return;
        if (field.isRate()) {
            c.save();
            c.translate(x, y);
            arrow(c, 0, em, field.label.equals("↓"));
            c.restore();
            float start = x + .66f * em;
            value(c, field.value, "", start, baseline(y), rateDigits, true);
            c.drawText(field.speedUnit(expandedRates), start + rateDigits + .06f * em, baseline(y), unit);
        } else {
            c.drawText(field.label, x, baseline(y), tag);
            value(c, field.value, field.unit, x + labelSlot, baseline(y), width - labelSlot, false);
        }
    }

    // Preserve the shared baseline and digit height even for three-digit temperatures.
    private void value(Canvas c, String digits, String suffix, float x, float y, float width, boolean center) {
        float measured = number.measureText(digits);
        float available = width - unit.measureText(suffix);
        float used = Math.min(measured, available);
        if (used <= 0) return;
        if (center) x += (available - used) / 2;
        c.save();
        c.translate(x, y);
        c.scale(used / measured, 1);
        c.drawText(digits, 0, 0, number);
        c.restore();
        if (!suffix.isEmpty()) c.drawText(suffix, x + used, y - (suffix.equals("°") ? .22f * em : 0), unit);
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
