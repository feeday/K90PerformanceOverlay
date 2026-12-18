package com.ppt.k90monitor;

/** Physical screen coordinates. All dimensions are in pixels, including the hole. */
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
    }

    final boolean portrait;
    final Box first, second;

    private CutoutLayout(boolean portrait, Box first, Box second) {
        this.portrait = portrait;
        this.first = first;
        this.second = second;
    }

    // Only used on known K90s when the ROM supplies no cutout. Rotation is Surface.ROTATION_*.
    static Box estimateK90(int w, int h, int rotation) {
        int shortSide = Math.min(w, h);
        int inset = Math.round(shortSide * .065f);
        int radius = Math.round(shortSide * .036f);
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
        if (hole == null || hole.width() <= 0 || hole.height() <= 0 ||
                hole.left < 0 || hole.top < 0 || hole.right > w || hole.bottom > h) return null;
        int cx = (hole.left + hole.right) / 2;
        int cy = (hole.top + hole.bottom) / 2;
        int side = Math.min(w, h);
        int edge = Math.max(1, Math.round(3 * density));
        int gap = Math.max(Math.round(4 * density), Math.round(side * .01f));
        if (w < h) {
            // Keep the clock, notifications, signal and battery outside the middle 39%.
            if (Math.abs(cx - w / 2) > w / 12 || Math.min(cy, h - cy) > side / 7) return null;
            int reserve = Math.round(w * .305f);
            int width = Math.min(Math.round(80 * density),
                    Math.min(hole.left, w - hole.right) - gap - reserve);
            int height = Math.min(Math.round(34 * density), Math.round(side * .083f));
            if (width < 44 * density || height < 23 * density) return null;
            int y = Math.max(edge, Math.min(cy - height / 2, h - edge - height));
            int end = hole.left - gap, start = hole.right + gap;
            return new CutoutLayout(true, new Box(end - width, y, end, y + height),
                    new Box(start, y, start + width, y + height));
        }
        if (Math.abs(cy - h / 2) > h / 12 || Math.min(cx, w - cx) > side / 7) return null;
        int width = Math.min(Math.round(132 * density), Math.round(side * .31f));
        int height = Math.round(19 * density);
        int end = hole.top - gap, start = hole.bottom + gap;
        if (width < 88 * density || end - height < edge || start + height > h - edge) return null;
        int x = cx < w / 2 ? edge : w - edge - width;
        return new CutoutLayout(false, new Box(x, end - height, x + width, end),
                new Box(x, start, x + width, start + height));
    }

    boolean near(float x, float y, int slop) {
        return x >= first.left - slop && x <= second.right + slop &&
                y >= first.top - slop && y <= second.bottom + slop;
    }

    /** Same data and reading order in the two panes and the original floating box. */
    static final class Readout {
        final String top, bottom, left, right;

        Readout(String freq, String cpuGpu, String batteryCooler, String traffic) {
            top = join(freq, cpuGpu, " ");
            bottom = join(batteryCooler, traffic, " ");
            left = join(freq, batteryCooler, "\n");
            right = join(cpuGpu, traffic, "\n");
        }

        static String join(String a, String b, String separator) {
            return a.isEmpty() ? b : b.isEmpty() ? a : a + separator + b;
        }
    }
}
