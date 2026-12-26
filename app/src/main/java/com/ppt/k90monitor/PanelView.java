package com.ppt.k90monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/** A single scalable drawing surface. All numeric slots stay fixed while samples change. */
final class PanelView extends View {
    private static final int INK = 0xfff3f7fc, SUB = 0xffb1c0d2, FAINT = 0xff879bb2;
    private static final int MINT = 0xff54e2bc, BLUE = 0xff74bdff, GOLD = 0xffffc474, LILAC = 0xffc2a6ff;
    private static final int TRACK = 0x455b738b, RULE = 0x405e7795;
    private static final int WIDTH = 232;
    private static final String NA = "—";
    private static final String[] UNITS = {"B", "K", "M", "G", "T"};
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private PanelReader.Frame frame;
    private RedMagicBridgeReader.State cooler;
    private NetworkDisplayReader.State net;
    private String access;
    private boolean mini;
    private int logicalHeight, maxW, maxH, zoom;
    private float scale;

    PanelView(Context context) {
        super(context);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setFontFeatureSettings("'tnum' 1");
        pen.setTextAlign(Paint.Align.CENTER);
        setVisibility(GONE);
    }

    void update(PanelReader.Frame frame, RedMagicBridgeReader.State cooler, NetworkDisplayReader.State net,
                String access, boolean mini, int zoom, int maxW, int maxH) {
        this.frame = frame;
        this.cooler = cooler;
        this.net = net;
        this.access = access;
        this.mini = mini;
        int height = mini ? 96 : 289 + 14 * Math.max(0, frame.cores.size() - 8) + (cooler == null ? 0 : 20);
        if (this.zoom != zoom || this.maxW != maxW || this.maxH != maxH || logicalHeight != height) {
            this.zoom = zoom;
            this.maxW = maxW;
            this.maxH = maxH;
            logicalHeight = height;
            requestLayout();
        }
        MetricReader.Snapshot m = frame.metrics;
        setContentDescription(access + "  CPU " + percent(m.cpuUsage) + " " + temp(m.cpuTempC)
                + "  GPU " + percent(m.gpuUsage) + " " + temp(m.gpuTempC) + "  电池 " + percent(m.batteryLevel)
                + "  内存 " + percent(m.memUsage) + "  FPS " + decimal(frame.fps, "%.1f")
                + "  下载 " + speed(net.downBytesPerSec) + "  上传 " + speed(net.upBytesPerSec)
                + (mini ? "  单击展开" : "  单击收起"));
        invalidate();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        if (logicalHeight <= 0) { setMeasuredDimension(1, 1); return; }
        int width = maxW, height = maxH;
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) width = Math.min(width, MeasureSpec.getSize(widthSpec));
        if (MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED) height = Math.min(height, MeasureSpec.getSize(heightSpec));
        float desired = getResources().getDisplayMetrics().density * zoom / 100f;
        scale = Math.min(desired, Math.min(Math.max(1, width) / (float) WIDTH,
                Math.max(1, height) / (float) logicalHeight));
        setMeasuredDimension(Math.round(WIDTH * scale), Math.round(logicalHeight * scale));
    }

    @Override protected void onDraw(Canvas c) {
        if (frame == null || scale <= 0) return;
        c.save();
        c.scale(scale, scale);
        MetricReader.Snapshot s = frame.metrics;
        header(c);
        float step = (logicalHeight - (cooler == null ? 0 : 20) - 29) / 4f;
        float first = mini ? 54 : 27 + step / 2 - 6;
        float dx = mini ? 57 : 0, dy = mini ? 0 : step;
        float x = mini ? 30.5f : 32;
        dial(c, x, first, "CPU", s.cpuUsage, decimal(s.cpuFreqMHz / 1000f, "%.2f GHz"), MINT);
        dial(c, x + dx, first + dy, "GPU", s.gpuUsage,
                Float.isFinite(s.gpuFreqMHz) ? decimal(s.gpuFreqMHz, "%.0f MHz") : temp(s.gpuTempC), BLUE);
        dial(c, x + 2 * dx, first + 2 * dy, "BAT", s.batteryLevel, temp(s.batteryTempC), GOLD);
        dial(c, x + 3 * dx, first + 3 * dy, "RAM", s.memUsage,
                s.memTotalBytes > 0 ? fmt("%.1f GiB", s.memUsedBytes / 1073741824.0) : NA, LILAC);
        if (!mini) details(c, s);
        c.restore();
    }

    private void header(Canvas c) {
        line(c, 10, 14, 14, 14, 1.7f, MINT);
        line(c, 14, 14, 17, 8, 1.7f, MINT);
        line(c, 17, 8, 21, 19, 1.7f, MINT);
        line(c, 21, 19, 24, 13, 1.7f, MINT);
        line(c, 24, 13, 28, 13, 1.7f, MINT);
        label(c, "K90", 32, 62, 13.5f, 12, INK, true);
        int accent = access.equals("ROOT") ? MINT : access.equals("APP") ? BLUE : GOLD;
        label(c, access, 65, 125, 13.5f, 9.5f, accent, true);
        label(c, "FPS", 139, 161, 13.5f, 9, SUB, true);
        label(c, decimal(frame.fps, "%.1f"), 164, 202, 13.5f, 12.5f, INK, true);
        int direction = mini ? 1 : -1;
        line(c, 212, 14 - 2 * direction, 216, 14 + 2 * direction, 1.5f, SUB);
        line(c, 216, 14 + 2 * direction, 220, 14 - 2 * direction, 1.5f, SUB);
        line(c, 9, 26, 223, 26, .8f, RULE);
    }

    private void dial(Canvas c, float x, float y, String name, float pct, String caption, int color) {
        float radius = mini ? 19.5f : 20.5f;
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(3.3f);
        pen.setColor(TRACK);
        c.drawCircle(x, y, radius, pen);
        if (Float.isFinite(pct) && pct > 0) {
            pen.setColor(color);
            c.drawArc(x - radius, y - radius, x + radius, y + radius,
                    -90, Math.min(100, pct) * 3.6f, false, pen);
        }
        label(c, name, x - 15, x + 15, y - 6.3f, 8.2f, color, true);
        label(c, percent(pct), x - 16, x + 16, y + 5.4f, 11.3f, INK, true);
        label(c, caption, x - 26, x + 26, y + 30, 9.6f, SUB, false);
    }

    private void details(Canvas c, MetricReader.Snapshot s) {
        line(c, 62, 35, 62, logicalHeight - (cooler == null ? 10 : 29), .7f, RULE);
        label(c, "CPU", 68, 93, 39, 9.2f, MINT, true);
        label(c, temp(s.cpuTempC), 94, 140, 39, 11.3f, INK, true);
        label(c, "GPU", 150, 175, 39, 9.2f, BLUE, true);
        label(c, temp(s.gpuTempC), 176, 223, 39, 11.3f, INK, true);
        label(c, "RAM", 68, 93, 55, 9.2f, LILAC, true);
        String memory = s.memTotalBytes <= 0 ? NA : fmt("%.1f / %.1f GiB",
                s.memUsedBytes / 1073741824.0, s.memTotalBytes / 1073741824.0);
        label(c, memory, 96, 223, 55, 11, INK, false);
        label(c, "SWP", 68, 93, 71, 9, SUB, true);
        label(c, percent(frame.swap), 94, 131, 71, 10.8f, INK, false);
        label(c, "GMEM", 134, 168, 71, 9, SUB, true);
        label(c, frame.gpuBytes < 0 ? NA : fmt("%.0f MiB", frame.gpuBytes / 1048576.0),
                170, 223, 71, 10.8f, INK, false);
        label(c, "DDR", 68, 93, 87, 9, SUB, true);
        label(c, temp(frame.ddrC), 94, 140, 87, 10.8f, INK, false);
        label(c, decimal(frame.ddrMHz, "%.0f MHz"), 145, 223, 87, 10.8f, INK, false);
        line(c, 70, 97, 222, 97, .75f, RULE);
        cpuRows(c);
        int y = 232 + Math.max(0, frame.cores.size() - 8) * 14;
        line(c, 70, y, 222, y, .75f, RULE);
        label(c, "BAT", 68, 93, y + 11, 9.2f, GOLD, true);
        label(c, decimal(s.volts, "%.2f V"), 95, 149, y + 11, 11, INK, false);
        float watts = PanelCounters.power(s.volts, s.microamps);
        label(c, decimal(watts, "%+.2f W"), 153, 223, y + 11, 11, INK, false);
        rates(c, frame.storage, "读", "写", frame.readBps, frame.writeBps, y + 28);
        rates(c, "NET", "↓", "↑", net.downBytesPerSec, net.upBytesPerSec, y + 45);
        if (cooler != null) {
            line(c, 10, y + 56, 222, y + 56, .75f, RULE);
            label(c, "背夹", 6, 55, y + 67, 9, BLUE, true);
            label(c, temp(cooler.clampTempC), 58, 104, y + 67, 10.5f, INK, false);
            label(c, cooler.fanRpm + " RPM", 106, 168, y + 67, 10.5f, INK, false);
            label(c, decimal(cooler.powerW, "%.1f W"), 170, 223, y + 67, 10.5f, INK, false);
        }
    }

    private void cpuRows(Canvas c) {
        boolean inst = !frame.instructions.isEmpty();
        float edge = inst ? 182 : 223;
        label(c, "核", 68, 84, 106, 8.7f, FAINT, true);
        label(c, "MHz", 85, 119, 106, 8.7f, FAINT, true);
        label(c, "负载", 122, edge, 106, 8.7f, FAINT, true);
        if (inst) label(c, "M 指令/s", 184, 223, 106, 8.5f, FAINT, true);
        if (frame.cores.isEmpty()) label(c, "逐核数据不可用", 70, 222, 169, 10, FAINT, false);
        int index = 0;
        float row = frame.cores.size() > 8 ? 14 : 112f / Math.max(1, frame.cores.size());
        String policy = null;
        boolean alternate = false;
        for (CpuDiagnostics.Core core : frame.cores.values()) {
            float y = 114 + (index++ + .5f) * row;
            if (policy != null && !policy.equals(core.policy)) alternate = !alternate;
            policy = core.policy;
            int color = alternate ? BLUE : MINT;
            boolean off = "0".equals(core.online);
            label(c, Integer.toString(core.id), 68, 84, y, 9.6f, color, true);
            label(c, off ? "离线" : core.cur <= 0 ? NA : Long.toString(Math.round(core.cur / 1000.0)),
                    85, 119, y, 10.6f, INK, false);
            float load = off ? Float.NaN : frame.loads.getOrDefault(core.id, Float.NaN);
            float end = edge - 34;
            line(c, 124, y, end, y, 3.8f, TRACK);
            if (Float.isFinite(load) && load > 0)
                line(c, 124, y, 124 + (end - 124) * load / 100, y, 3.8f, color);
            label(c, percent(load), edge - 30, edge, y, 10.1f, INK, false);
            if (inst) label(c, off ? NA : decimal(frame.instructions.getOrDefault(core.id, Float.NaN), "%.0f"),
                    185, 223, y, 9.8f, SUB, false);
        }
    }

    private void rates(Canvas c, String label, String left, String right, double down, double up, int y) {
        label(c, label, 68, 93, y, 9.2f, SUB, true);
        label(c, left, 95, 106, y, 10, MINT, true);
        label(c, speed(down), 107, 155, y, 10.2f, INK, false);
        label(c, right, 159, 170, y, 10, BLUE, true);
        label(c, speed(up), 171, 223, y, 10.2f, INK, false);
    }

    private void line(Canvas c, float x, float y, float x2, float y2, float stroke, int color) {
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(stroke);
        pen.setColor(color);
        c.drawLine(x, y, x2, y2, pen);
    }

    private void label(Canvas c, String text, float left, float right, float y, float size, int color, boolean strong) {
        pen.setStyle(Paint.Style.FILL);
        pen.setTypeface(strong ? bold : medium);
        pen.setColor(NA.equals(text) ? FAINT : color);
        pen.setTextSize(size);
        float width = pen.measureText(text);
        if (width > right - left) pen.setTextSize(size * (right - left) / width);
        c.drawText(text, (left + right) * .5f, y - (pen.ascent() + pen.descent()) * .5f, pen);
    }

    private static String fmt(String format, Object... args) { return String.format(Locale.US, format, args); }
    private static String decimal(float v, String format) { return Float.isFinite(v) ? fmt(format, v) : NA; }
    private static String percent(float v) { return decimal(v, "%.0f%%"); }
    private static String temp(float v) { return decimal(v, "%.1f°C"); }
    private static String speed(double bps) {
        if (!Double.isFinite(bps) || bps < 0) return NA;
        int unit = 0;
        while (bps >= 1024 && unit < UNITS.length - 1) { unit++; bps /= 1024; }
        return fmt(unit > 0 && bps < 100 ? "%.1f%s/s" : "%.0f%s/s", bps, UNITS[unit]);
    }
}
