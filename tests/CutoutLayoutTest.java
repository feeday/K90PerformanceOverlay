package com.ppt.k90monitor;

import com.ppt.k90monitor.CutoutLayout.Box;
import com.ppt.k90monitor.CutoutLayout.Readout;

/** Standalone JVM regression test. No Android device or test library required. */
public final class CutoutLayoutTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void verify(int w, int h, float density, int rotation, Box hole) {
        CutoutLayout layout = CutoutLayout.fit(w, h, density, hole);
        check(layout != null, "No layout at " + w + "x" + h + " rotation " + rotation);
        Box a = layout.first, b = layout.second;
        for (Box box : new Box[]{a, b}) {
            check(box.left >= 0 && box.top >= 0 && box.right <= w && box.bottom <= h, "Off screen");
            check(box.width() > 0 && box.height() > 0, "Empty pane");
            check(layout.near(box.left, box.top, 0), "Cannot snap back to pane");
        }
        check(layout.near((hole.left + hole.right) / 2f, (hole.top + hole.bottom) / 2f, 0),
                "Cannot snap back to lens");
        check(!layout.near(w / 2f, h / 2f, 25), "Drag to display center must undock");
        if (layout.portrait) {
            check(rotation == 0 || rotation == 2, "Wrong portrait orientation");
            check(a.right < hole.left && hole.right < b.left, "Portrait overlap");
            check(a.left >= .30 * w && b.right <= .70 * w, "Status icon overlap");
            check((a.top < h / 2) == (rotation == 0), "Wrong end");
        } else {
            check(rotation == 1 || rotation == 3, "Wrong landscape orientation");
            check(a.bottom < hole.top && hole.bottom < b.top, "Landscape overlap");
            check((a.left < w / 2) == (rotation == 1), "Wrong side");
        }
    }

    public static void main(String[] args) {
        // Simulated lens rectangles on the two screenshot canvases, including a 180° flip.
        verify(943, 2048, 2.2f, 0, new Box(450, 42, 493, 85));
        verify(2048, 943, 2.2f, 1, new Box(42, 450, 85, 493));
        verify(2048, 943, 2.2f, 3, new Box(1963, 450, 2006, 493));
        verify(943, 2048, 2.2f, 2, new Box(450, 1963, 493, 2006));
        verify(1080, 2340, 2.75f, 0, new Box(488, 0, 592, 106));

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

        Readout r = new Readout("F:2.44G", "C:41 G:40", "B:34", "↓1009B ↑1.3K");
        check(r.left.equals("F:2.44G\nB:34") && r.right.equals("C:41 G:40\n↓1009B ↑1.3K"), "Portrait");
        check(r.top.equals("F:2.44G C:41 G:40") && r.bottom.equals("B:34 ↓1009B ↑1.3K"), "Free/landscape");
        r = new Readout("", "C:105", "B:43 R:-12", "");
        check(r.left.equals("B:43 R:-12") && r.right.equals("C:105"), "Missing fields or negative cooler");
        check(r.top.equals("C:105") && r.bottom.equals("B:43 R:-12"), "Unexpected whitespace");
        System.out.println("PASS: 5 lens rectangles, " + cases + " fallback layouts, invalid cutouts and readouts");
    }
}
