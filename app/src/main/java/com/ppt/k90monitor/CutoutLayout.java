package com.ppt.k90monitor;

/** One capsule in display coordinates, with text kept outside the camera and its rim. */
final class CutoutLayout {
    static final class Box {
        final int left, top, right, bottom;

        Box(int left, int top, int right, int bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }

        int width() { return right - left; }
        int height() { return bottom - top; }

        Box offset(int dx, int dy) {
            return new Box(left + dx, top + dy, right + dx, bottom + dy);
        }
    }

    final Box frame;
    // Portrait has two text columns. Landscape uses just the column toward screen center.
    final Box left, right;
    final int lensX, lensY;
    final float radius;

    private CutoutLayout(Box frame, Box left, Box right, int lensX, int lensY, float radius) {
        this.frame = frame;
        this.left = left;
        this.right = right;
        this.lensX = lensX;
        this.lensY = lensY;
        this.radius = radius;
    }

    // Only for known K90s when the ROM supplies no cutout. Rotation is Surface.ROTATION_*.
    static Box estimateK90(int w, int h, int rotation) {
        int shortSide = Math.min(w, h);
        int inset = Math.round(shortSide * .063f);
        int radius = Math.round(shortSide * .033f);
        int x = w / 2, y = h / 2;
        switch (rotation) {
            case 0: y = inset; break;
            case 1: x = inset; break;
            case 2: y = h - inset; break;
            case 3: x = w - inset; break;
            default: return null;
        }
        return new Box(x - radius, y - radius, x + radius, y + radius);
    }

    static CutoutLayout fit(int w, int h, float density, Box hole) {
        if (hole == null || hole.width() <= 0 || hole.height() <= 0 || density <= 0 ||
                hole.left < 0 || hole.top < 0 || hole.right > w || hole.bottom > h) return null;
        int cx = (hole.left + hole.right) / 2;
        int cy = (hole.top + hole.bottom) / 2;
        int side = Math.min(w, h);
        boolean portrait = w < h;
        int diameter = portrait ? hole.width() : hole.height();
        // Some ROMs extend the reported safe rectangle all the way to the bezel.
        if (hole.top == 0 && hole.height() > diameter) cy = hole.bottom - diameter / 2;
        if (hole.bottom == h && hole.height() > diameter) cy = hole.top + diameter / 2;
        if (hole.left == 0 && hole.width() > diameter) cx = hole.right - diameter / 2;
        if (hole.right == w && hole.width() > diameter) cx = hole.left + diameter / 2;

        int along = portrait ? cx : cy;
        int depth = portrait ? Math.min(cy, h - cy) : Math.min(cx, w - cx);
        if (Math.abs(along - side / 2) > side / 12 || depth > side / 7 || diameter > side / 9) return null;
        int half = Math.min(Math.round(Math.min(16 * density, side * .041f)), depth - 1);
        if (half < 11 * density) return null;
        float rim = Math.min(.85f * half, Math.max(.70f * half, diameter / 2f + density));
        int clearance = (int) Math.ceil(Math.max(rim, diameter / 2f) + 3.5f * density);
        int pad = Math.round(.44f * half);
        int y = cy - half, bottom = cy + half;

        if (portrait) {
            // Leave at least 30.5% of the status bar free at each end for system icons.
            int wing = Math.min(Math.round(83 * density), Math.min(cx, w - cx) - Math.round(.305f * w));
            if (wing - clearance - pad < 36 * density) return null;
            Box frame = new Box(cx - wing, y, cx + wing, bottom);
            return new CutoutLayout(frame, new Box(frame.left + pad, y, cx - clearance, bottom),
                    new Box(cx + clearance, y, frame.right - pad, bottom), cx, cy, rim);
        }

        // On its side the lens itself becomes the round end of the capsule.
        int width = Math.round(Math.min(84 * density, side * .194f));
        if (width < 58 * density) return null;
        if (cx < w / 2) {
            int start = Math.max(hole.right, cx + clearance);
            return new CutoutLayout(new Box(cx - half, y, start + width + pad, bottom),
                    null, new Box(start, y, start + width, bottom), cx, cy, rim);
        }
        int end = Math.min(hole.left, cx - clearance);
        return new CutoutLayout(new Box(end - width - pad, y, cx + half, bottom),
                new Box(end - width, y, end, bottom), null, cx, cy, rim);
    }

    // Portrait "up" always points toward the same physical bezel, even after a 180° flip.
    CutoutLayout alignedK90(int w, int h, int digitHeight, int trimPx) {
        int shift = Math.round(digitHeight / 2f) + trimPx;
        int dx = 0, dy = 0;
        if (w < h) {
            dy = lensY < h / 2 ? -shift : shift;
            dy = Math.max(1 - frame.top, Math.min(dy, h - 1 - frame.bottom));
        } else {
            dx = lensX < w / 2 ? -shift : shift;
            dx = Math.max(1 - frame.left, Math.min(dx, w - 1 - frame.right));
        }
        if (dx == 0 && dy == 0) return this;
        return new CutoutLayout(frame.offset(dx, dy),
                left == null ? null : left.offset(dx, dy), right == null ? null : right.offset(dx, dy),
                lensX + dx, lensY + dy, radius);
    }

    boolean near(float x, float y, int slop) {
        return x >= frame.left - slop && x <= frame.right + slop &&
                y >= frame.top - slop && y <= frame.bottom + slop;
    }

    static final class Field {
        final String label, value, unit;

        Field(String label, String value, String unit) {
            this.label = label;
            this.value = value;
            this.unit = unit;
        }

        static Field speed(String arrow, String speed) {
            int split = Math.max(0, speed.length() - 1);
            return new Field(arrow, speed.substring(0, split), speed.substring(split));
        }

        boolean isRate() { return label.equals("↓") || label.equals("↑"); }

        String speedUnit(boolean expanded) {
            if (!expanded || unit.isEmpty()) return unit;
            switch (unit) {
                case "B": return "B/s";
                case "K": return "KB/s";
                case "M": return "MB/s";
                case "G": return "GB/s";
                default: return unit;
            }
        }
    }

    static final class Column {
        final Field top, bottom;

        Column(Field top, Field bottom) {
            this.top = top;
            this.bottom = bottom;
        }

        boolean empty() { return top.value.isEmpty() && bottom.value.isEmpty(); }
    }

    /** Docked fields have stable columns. Free mode retains the original two strings. */
    static final class Readout {
        final Column frequencyBattery, chip, rates;
        final Field cooler;
        final String top, bottom;

        Readout(String frequency, String cpu, String gpu, String battery, String cooler, String down, String up) {
            frequencyBattery = new Column(new Field("F", frequency, "G"), new Field("B", battery, "°"));
            chip = new Column(new Field("C", cpu, "°"), new Field("G", gpu, "°"));
            rates = new Column(Field.speed("↓", down), Field.speed("↑", up));
            this.cooler = new Field("R", cooler, "°");
            top = compact(frequencyBattery.top, chip.top, chip.bottom);
            bottom = compact(frequencyBattery.bottom, this.cooler, rates.top, rates.bottom);
        }

        private static String compact(Field... row) {
            StringBuilder out = new StringBuilder();
            for (Field field : row) {
                if (field.value.isEmpty()) continue;
                if (out.length() > 0) out.append(' ');
                out.append(field.label);
                if (!field.isRate()) out.append(':');
                out.append(field.value);
                if (field.isRate() || field.label.equals("F")) out.append(field.unit);
            }
            return out.toString();
        }

        String text() {
            if (top.isEmpty()) return bottom.isEmpty() ? "—" : bottom;
            return bottom.isEmpty() ? top : top + "\n" + bottom;
        }
    }
}
