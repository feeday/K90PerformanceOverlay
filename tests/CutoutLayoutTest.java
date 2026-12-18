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

    public static void main(String[] args) {
        // Reported edge clearances inferred from the two v6.6 screenshots.
        verify(943, 2048, 2.4f, 0, new Box(440, 28, 503, 91));
        verify(2048, 943, 2.4f, 1, new Box(28, 440, 91, 503));
        verify(2048, 943, 2.4f, 3, new Box(1957, 440, 2020, 503));
        verify(943, 2048, 2.4f, 2, new Box(440, 1957, 503, 2020));
        verify(1080, 2340, 2.75f, 0, new Box(488, 0, 592, 106));
        Box inset = new Box(440, 0, 502, 90);
        check(CutoutLayout.fit(943, 2048, 2.4f, inset).lensY == 59, "Bezel padding moved lens");
        check(CutoutLayout.fit(2048, 943, 2.4f, new Box(1958, 440, 2048, 502)).lensX == 1989, "Right padding");

        int cases = 0;
        for (int side : new int[]{720, 943, 1080, 1156, 1220, 1440}) {
            for (int dp = 320; dp <= 520; dp += 10) {
                for (int rot = 0; rot < 4; rot++) {
                    int longSide = Math.round(side * 2.17f);
                    int w = rot % 2 == 0 ? side : longSide;
                    int h = rot % 2 == 0 ? longSide : side;
                    verify(w, h, (float) side / dp, rot, CutoutLayout.estimateK90(w, h, rot));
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
        check(r.lower[2].value.equals("1009") && r.lower[2].unit.equals("B"), "Speed and unit");
        r = new Readout("", "105", "", "43", "-12", "", "");
        check(r.text().equals("C:105\nB:43 R:-12"), "Missing fields or negative cooler");
        check(new Readout("", "76", "", "", "", "0B", "1B").splitByRow, "Empty portrait column");
        check(new Readout("", "", "", "", "", "", "").text().equals("—"), "Missing values");
        System.out.println("PASS: four orientations, bezel offsets, " + cases + " fallback layouts and readouts");
    }
}
