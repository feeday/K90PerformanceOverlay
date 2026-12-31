package com.ppt.k90monitor;

/** One capsule in display coordinates, with text kept outside the camera and its rim. */
final class CutoutLayout {
    enum Device {
        K90("K90"), K100_PRO_MAX("K100"), OTHER("SYS");

        final String label;
        Device(String label) { this.label = label; }

        static Device identify(String model, String device) {
            String name = model == null ? "" : model.replace(" ", "").replace("-", "");
            if ("M098FE".equalsIgnoreCase(name) || "songyuan".equalsIgnoreCase(device)
                    || "RedmiK100ProMax".equalsIgnoreCase(name) || "K100ProMax".equalsIgnoreCase(name))
                return K100_PRO_MAX;
            if ("2510DRK44C".equalsIgnoreCase(name) || "annibale".equalsIgnoreCase(device)
                    || "RedmiK90".equalsIgnoreCase(name)) return K90;
            return OTHER;
        }
    }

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

    // Only known center-hole phones may fall back to an estimate. The status
    // bar is a useful depth hint in upright portrait, never in landscape.
    static Box estimate(Device device, int w, int h, int rotation, int statusBar) {
        if (device == Device.OTHER || (w < h) != (rotation % 2 == 0)) return null;
        int shortSide = Math.min(w, h);
        int inset = Math.round(shortSide * .063f);
        if (device == Device.K100_PRO_MAX && rotation == 0
                && statusBar >= shortSide * .10f && statusBar <= shortSide * .16f) {
            inset = Math.round(statusBar / 2f);
        }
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
        int width = Math.round(Math.min(96 * density, side * .225f));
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
    CutoutLayout aligned(Device device, int w, int h, int digitHeight, int trimPx) {
        // The half-digit correction is specific to the original K90 calibration.
        int shift = (device == Device.K90 ? Math.round(digitHeight / 2f) : 0) + trimPx;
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

    // Leave the right-hand status icons clear on crowded dual-SIM displays.
    // In landscape the layout already has a single inward-facing column.
    CutoutLayout leftOnly(int screenWidth) {
        if (left == null || right == null) return this;
        int edge = Math.min(frame.left, Math.round(screenWidth * .28f));
        int pad = left.left - frame.left;
        Box body = new Box(edge, frame.top, lensX + frame.height() / 2, frame.bottom);
        Box area = new Box(edge + pad, left.top, left.right, left.bottom);
        return new CutoutLayout(body, area, null, lensX, lensY, radius);
    }

    // Trim the empty wing when only one group is requested. The lens never moves.
    CutoutLayout forReadout(Readout data) {
        if (left == null || right == null || (data.hasLeft() && data.hasRight())) return this;
        int cap = frame.height() / 2;
        Box body = new Box(data.hasLeft() ? frame.left : lensX - cap, frame.top,
                data.hasRight() ? frame.right : lensX + cap, frame.bottom);
        return new CutoutLayout(body, left, right, lensX, lensY, radius);
    }

    /** Null hides a field. A missing sample keeps its slot and shows a dash. */
    static final class Readout {
        final String frequency, tempLabel, temperature, power, down, up;
        final String top, bottom;

        Readout(String frequency, String tempLabel, String temperature, String power,
                String down, String up, String cooler) {
            this.frequency = frequency;
            this.tempLabel = tempLabel;
            this.temperature = temperature;
            this.power = power;
            this.down = down;
            this.up = up;
            String network = join(down == null ? "" : "↓" + down, up == null ? "" : "↑" + up);
            top = join(metric("CPU", frequency, " GHz"), metric("PWR", power, " W"));
            bottom = join(metric(tempLabel, temperature, "°C"), network.isEmpty() ? "" : "NET " + network,
                    metric("FAN", cooler, "°C"));
        }

        boolean hasLeft() { return frequency != null || temperature != null; }
        boolean hasRight() { return power != null || down != null || up != null; }

        private static String metric(String name, String value, String unit) {
            if (value == null) return "";
            return name + " " + value + ("—".equals(value) ? "" : unit);
        }

        private static String join(String... fields) {
            StringBuilder out = new StringBuilder();
            for (String field : fields) {
                if (field.isEmpty()) continue;
                if (out.length() > 0) out.append(' ');
                out.append(field);
            }
            return out.toString();
        }

        String text() {
            if (top.isEmpty()) return bottom.isEmpty() ? "—" : bottom;
            return bottom.isEmpty() ? top : top + "\n" + bottom;
        }
    }
}
