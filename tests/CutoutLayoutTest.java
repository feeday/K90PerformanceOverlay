package com.ppt.k90monitor;

import com.ppt.k90monitor.CutoutLayout.Box;
import com.ppt.k90monitor.CutoutLayout.Readout;
import com.ppt.k90monitor.CutoutLayout.Device;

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
            CutoutLayout leftOnly = l.leftOnly(w);
            check(leftOnly.left.width() >= l.left.width() && leftOnly.right == null, "Left-only text area");
            check(leftOnly.left.right < hole.left && leftOnly.lensX == l.lensX
                    && leftOnly.lensY == l.lensY, "Left-only reading must not overlap center lens");
            check(leftOnly.frame.right == l.lensX + frame.height() / 2
                    && leftOnly.frame.left >= w * .27, "Left-only layout must leave icon space");
        } else {
            check(l.leftOnly(w) == l, "Portrait preference should not move landscape data");
            check((l.left == null) == (rotation == 1) && (l.right == null) == (rotation == 3),
                    "Landscape data must be on the inner side");
            check((frame.left < w / 2) == (rotation == 1), "Wrong side");
            check(frame.height() <= .085f * h && frame.width() <= .34f * h, "Excess video coverage");
        }
    }

    private static void verifyOffset(int w, int h, CutoutLayout base, int rotation) {
        final int[] x = {0, -1, 0, 1}, y = {-1, 0, 1, 0};
        for (int trim : new int[]{-24, -1, 0, 1, 24}) {
            CutoutLayout shifted = base.aligned(Device.K90, w, h, 18, trim);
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
        check(base.aligned(Device.K90, w, h, 17, -9) == base, "Half-pixel rounding or reset");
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
        check(CutoutLayout.fit(943, 2048, 2.4f, inset).aligned(Device.K90, 943, 2048, 18, 0).lensY == 50,
                "K90 should move up half of an 18 px digit");
        check(CutoutLayout.fit(2048, 943, 2.4f, new Box(1958, 440, 2048, 502)).lensX == 1989, "Right padding");

        check(Device.identify("M098FE", "") == Device.K100_PRO_MAX, "K100 model ID");
        check(Device.identify("REDMI K100 Pro Max", "") == Device.K100_PRO_MAX, "Marketing name");
        check(Device.identify("unknown", "songyuan") == Device.K100_PRO_MAX, "K100 device");
        check(Device.identify("2510DRK44C", "") == Device.K90, "K90 model ID");
        check(Device.identify("REDMI K100 Pro", "") == Device.OTHER, "Unrelated model");
        check(CutoutLayout.estimate(Device.OTHER, 943, 2048, 0, 120) == null, "Unknown phone fallback");
        check(CutoutLayout.estimate(Device.K100_PRO_MAX, 2048, 943, 0, 120) == null, "Rotation mismatch");
        Box status = CutoutLayout.estimate(Device.K100_PRO_MAX, 943, 2048, 0, 126);
        check((status.top + status.bottom) / 2 == 63, "Status bar fallback");
        check(CutoutLayout.fit(943, 2048, 2.4f, inset).aligned(Device.K100_PRO_MAX, 943, 2048, 18, 0)
                .lensY == 59, "Do not apply the K90 offset to K100");
        int cases = 0;
        for (int side : new int[]{720, 943, 1080, 1156, 1220, 1440}) {
            for (int dp = 320; dp <= 520; dp += 10) {
                for (int rot = 0; rot < 4; rot++) {
                    int longSide = Math.round(side * 2.17f);
                    int w = rot % 2 == 0 ? side : longSide;
                    int h = rot % 2 == 0 ? longSide : side;
                    for (Device device : new Device[]{Device.K90, Device.K100_PRO_MAX}) {
                        Box hole = CutoutLayout.estimate(device, w, h, rot, 0);
                        verify(w, h, (float) side / dp, rot, hole);
                        CutoutLayout base = CutoutLayout.fit(w, h, (float) side / dp, hole);
                        if (device == Device.K90) verifyOffset(w, h, base, rot);
                        else {
                            check(base.aligned(device, w, h, 18, 0) == base, "Mirror camera position");
                            CutoutLayout onePx = base.aligned(device, w, h, 18, 1);
                            check(onePx.lensX - base.lensX == new int[]{0,-1,0,1}[rot]
                                    && onePx.lensY - base.lensY == new int[]{-1,0,1,0}[rot], "Trim rotation");
                            for (int trim : new int[]{-48, 48}) {
                                Box frame = base.aligned(device, w, h, 18, trim).frame;
                                check(frame.left >= 1 && frame.top >= 1 && frame.right < w && frame.bottom < h,
                                        "K100 trim clips capsule");
                            }
                        }
                        cases++;
                    }
                }
            }
        }
        check(CutoutLayout.fit(1600, 2560, 2, null) == null, "Tablet without cutout");
        check(CutoutLayout.fit(1080, 2340, 3, new Box(20, 50, 80, 110)) == null, "Corner camera");
        check(CutoutLayout.fit(1080, 2340, 3, new Box(340, 0, 740, 110)) == null, "Wide notch");
        check(CutoutLayout.fit(1080, 2340, 3, new Box(487, -5, 590, 86)) == null, "Invalid bounds");

        Readout r = new Readout("1.56", "TEMP", "37.0", "-2.02", "114K", "2.7K", null);
        check(r.text().equals("CPU 1.56 GHz PWR -2.02 W\nTEMP 37.0°C NET ↓114K ↑2.7K"), "Free rows");
        r = new Readout(null, "BAT", "38.2", null, null, "0B", "-12");
        check(r.text().equals("BAT 38.2°C NET ↑0B FAN -12°C"), "Selected sensor, idle upload");
        r = new Readout("—", "GPU", "—", "—", "—", null, null);
        check(r.text().equals("CPU — PWR —\nGPU — NET ↓—"), "Unavailable values");
        CutoutLayout portrait = CutoutLayout.fit(943, 2048, 2.4f, inset);
        CutoutLayout one = portrait.forReadout(new Readout("1.02", null, null, null, null, null, null));
        check(one.lensX == portrait.lensX && one.frame.right < portrait.frame.right
                && one.frame.right >= one.lensX + one.radius, "Clock only");
        one = portrait.forReadout(new Readout(null, null, null, null, "—", "—", null));
        check(one.lensX == portrait.lensX && one.frame.left > portrait.frame.left
                && one.frame.left <= one.lensX - one.radius, "Rates only");
        one = portrait.forReadout(new Readout(null, null, null, "+5.00", null, null, null));
        check(one.frame.left > portrait.frame.left && one.frame.right == portrait.frame.right, "Power only");
        System.out.println("PASS: four orientations, bezel offsets, " + cases + " fallback layouts and readouts");
    }
}
