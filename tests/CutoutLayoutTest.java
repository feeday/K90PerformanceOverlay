package com.ppt.k90monitor;

import com.ppt.k90monitor.CutoutLayout.Box;
import com.ppt.k90monitor.CutoutLayout.Readout;

/** Standalone JVM regression test. No Android device or test library required. */
public final class CutoutLayoutTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void verify(int w, int h, float density, int rotation, Box hole) {
        CutoutLayout l = CutoutLayout.fit(w, h, density, hole);
        check(l != null, "No layout at " + w + "x" + h + " rotation " + rotation);
        Box frame = l.frame;
        check(frame.left >= 0 && frame.top >= 0 && frame.right <= w && frame.bottom <= h, "Off screen");
        check(l.lensX - l.radius >= frame.left && l.lensX + l.radius <= frame.right
                && l.lensY - l.radius >= frame.top && l.lensY + l.radius <= frame.bottom, "Ring clipped");
        check(l.near(l.lensX, l.lensY, 0), "Cannot snap back to lens");
        check(!l.near(w / 2f, h / 2f, 25), "Drag to display center must undock");
        for (Box box : new Box[]{l.left, l.right}) {
            if (box == null) continue;
            check(box.width() > 0 && box.height() > 0, "Empty text box");
            check(box.left >= frame.left && box.right <= frame.right, "Text outside capsule");
            check(box.right <= hole.left || box.left >= hole.right, "Text overlaps lens");
            check(box.right < l.lensX - l.radius || box.left > l.lensX + l.radius, "Text overlaps ring");
            check(l.near(box.left, box.top, 0), "Cannot snap back to capsule");
        }
        if (rotation == 0 || rotation == 2) {
            check(l.left != null && l.right != null, "Missing portrait column");
            check(frame.left >= .30 * w && frame.right <= .70 * w, "Status icon overlap");
            check((frame.top < h / 2) == (rotation == 0), "Wrong end");
            check(frame.left + frame.right == 2 * l.lensX, "Portrait capsule off center");
        } else {
            check((l.left == null) == (rotation == 1) && (l.right == null) == (rotation == 3),
                    "Landscape data must be on the inner side");
            check((frame.left < w / 2) == (rotation == 1), "Wrong side");
            check(frame.height() <= .085f * h && frame.width() <= .34f * h, "Excess video coverage");
        }
    }

    private static void verifyOffset(int w, int h, CutoutLayout base, int rotation) {
        final int[] x = {0, -1, 0, 1}, y = {-1, 0, 1, 0};
        for (int trim : new int[]{-24, -1, 0, 1, 24}) {
            CutoutLayout shifted = base.alignedK90(w, h, 18, trim);
            int dx = shifted.lensX - base.lensX, dy = shifted.lensY - base.lensY;
            if (Math.abs(trim) <= 1) {
                check(dx == x[rotation] * (9 + trim) && dy == y[rotation] * (9 + trim),
                        "Wrong K90 offset for rotation " + rotation);
            }
            check(shifted.frame.left >= 1 && shifted.frame.top >= 1 &&
                    shifted.frame.right < w && shifted.frame.bottom < h, "Offset clips capsule");
            check(shifted.radius == base.radius, "Offset resized ring");
            Box[] before = {base.frame, base.left, base.right};
            Box[] after = {shifted.frame, shifted.left, shifted.right};
            for (int i = 0; i < before.length; i++) {
                Box a = before[i], b = after[i];
                if (a == null) continue;
                check(b.left == a.left + dx && b.top == a.top + dy && b.right == a.right + dx
                        && b.bottom == a.bottom + dy, "Window, ring and text must move together");
            }
            check(shifted.near(shifted.frame.left, shifted.frame.top, 0), "Snap target was not moved");
        }
        check(base.alignedK90(w, h, 17, -9) == base, "Half-pixel rounding or reset");
    }

    public static void main(String[] args) {
        // Reported edge clearances inferred from the two v6.6 screenshots.
        verify(943, 2048, 2.4f, 0, new Box(440, 28, 503, 91));
        verify(2048, 943, 2.4f, 1, new Box(28, 440, 91, 503));
        verify(2048, 943, 2.4f, 3, new Box(1957, 440, 2020, 503));
        verify(943, 2048, 2.4f, 2, new Box(440, 1957, 503, 2020));
        verify(1080, 2340, 2.75f, 0, new Box(488, 0, 592, 106));
        Box inset = new Box(440, 0, 502, 90);
        check(CutoutLayout.fit(943, 2048, 2.4f, inset).lensY == 59, "Bezel padding moved lens");
        check(CutoutLayout.fit(943, 2048, 2.4f, inset).alignedK90(943, 2048, 18, 0).lensY == 50,
                "K90 should move up half of an 18 px digit");
        check(CutoutLayout.fit(2048, 943, 2.4f, new Box(1958, 440, 2048, 502)).lensX == 1989, "Right padding");

        int cases = 0;
        for (int side : new int[]{720, 943, 1080, 1156, 1220, 1440}) {
            for (int dp = 320; dp <= 520; dp += 10) {
                for (int rot = 0; rot < 4; rot++) {
                    int longSide = Math.round(side * 2.17f);
                    int w = rot % 2 == 0 ? side : longSide;
                    int h = rot % 2 == 0 ? longSide : side;
                    Box hole = CutoutLayout.estimateK90(w, h, rot);
                    verify(w, h, (float) side / dp, rot, hole);
                    verifyOffset(w, h, CutoutLayout.fit(w, h, (float) side / dp, hole), rot);
                    cases++;
                }
            }
        }
        check(CutoutLayout.fit(1600, 2560, 2, null) == null, "Tablet without cutout");
        check(CutoutLayout.fit(1080, 2340, 3, new Box(20, 50, 80, 110)) == null, "Corner camera");
        check(CutoutLayout.fit(1080, 2340, 3, new Box(340, 0, 740, 110)) == null, "Wide notch");
        check(CutoutLayout.fit(1080, 2340, 3, new Box(487, -5, 590, 86)) == null, "Invalid bounds");

        Readout r = new Readout("2.44", "41", "40", "34", "", "1009B", "1.3K");
        check(r.top.equals("F:2.44G C:41 G:40") && r.bottom.equals("B:34 ↓1009B ↑1.3K"), "Free mode");
        check(r.frequency.label.equals("F") && r.frequency.value.equals("2.44"), "Isolated frequency");
        check(r.temperatures.length == 3 && r.temperatures[0].label.equals("C")
                && r.temperatures[0].value.equals("41") && r.temperatures[1].label.equals("G")
                && r.temperatures[1].value.equals("40") && r.temperatures[2].label.equals("B")
                && r.temperatures[2].value.equals("34"), "CPU, GPU, battery on the top row");
        check(r.rates.length == 2 && r.rates[0].label.equals("↓") && r.rates[0].value.equals("1009")
                && r.rates[0].unit.equals("B") && r.rates[1].label.equals("↑")
                && r.rates[1].value.equals("1.3") && r.rates[1].unit.equals("K"), "Both rates on one row");
        r = new Readout("", "105", "", "43", "-12", "", "");
        check(r.text().equals("C:105\nB:43 R:-12"), "Missing fields or negative cooler");
        check(r.rates.length == 0 && r.temperatures.length == 3 && r.temperatures[1].label.equals("B")
                && r.temperatures[2].value.equals("-12"), "No gap for unavailable GPU or network");
        r = new Readout("1.02", "42", "41", "37", "", "0B", "0B");
        check(r.temperatures.length == 3 && r.rates.length == 2 && r.rates[0].value.equals("0")
                && r.rates[1].value.equals("0"), "Idle network is still a reading");
        r = new Readout("1.79", "42", "40", "33", "-3", "2.0M", "1.2G");
        check(r.temperatures.length == 4 && r.temperatures[3].label.equals("R")
                && r.temperatures[3].value.equals("-3"), "Cooler belongs after battery");
        check(r.text().equals("F:1.79G C:42 G:40\nB:33 R:-3 ↓2.0M ↑1.2G"), "Free mode with cooler");
        r = new Readout("", "", "", "", "", "", "38K");
        check(r.frequency.value.isEmpty() && r.temperatures.length == 0 && r.rates.length == 1
                && r.rates[0].label.equals("↑") && r.text().equals("↑38K"), "Upload only");
        check(new Readout("", "", "", "", "", "", "").text().equals("—"), "Missing values");
        System.out.println("PASS: four orientations, bezel offsets, " + cases + " fallback layouts and readouts");
    }
}
