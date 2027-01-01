package com.ppt.k90monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import java.util.EnumSet;
import java.util.Locale;

import static com.ppt.k90monitor.DisplayItem.*;

/** A single scalable drawing surface. All numeric slots stay fixed while samples change. */
final class PanelView extends View {
    private static final int INK = 0xfff3f7fc, SUB = 0xffb1c0d2, FAINT = 0xff879bb2;
    private static final int MINT = 0xff54e2bc, BLUE = 0xff74bdff, GOLD = 0xffffc474, LILAC = 0xffc2a6ff;
    private static final int TRACK = 0x455b738b, RULE = 0x405e7795;
    static final int WIDTH = 232, EDGE = 9;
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
    private EnumSet<DisplayItem> items;
    private PanelLayout layout;
    private int logicalHeight, maxW, maxH, zoom;
    private float scale;
    private boolean processMode, applications, tableGesture, moved, multiTouch;
    private float downX, downY, lastY, scroll;
    private PanelProcesses.Snapshot processSample, pendingProcesses;
    private PanelProcesses.Row tapped;
    private long lastTap;
    private float lastTapX, lastTapY;
    private int lastIndex = -1;
    private Runnable onTableChanged = () -> {};
    interface OnRowAction { void request(PanelProcesses.Row row, boolean application); }
    private OnRowAction onRowAction = (row, app) -> {};

    void setTableChanged(Runnable listener) { onTableChanged = listener; }
    void setRowAction(OnRowAction listener) { onRowAction = listener; }
    boolean showingProcesses() { return processMode && layout != null && layout.cores; }
    boolean showingApps() { return showingProcesses() && applications; }

    void setProcesses(PanelProcesses.Snapshot snapshot) {
        if (tableGesture && snapshot != null) { pendingProcesses = snapshot; return; }
        if (snapshot == null || (processSample != null && snapshot.root != processSample.root))
            resetTap();
        processSample = pendingProcesses = snapshot;
        clampScroll();
        invalidate();
    }

    private java.util.List<PanelProcesses.Row> rows() {
        return processSample == null ? java.util.Collections.emptyList() : processSample.list(applications);
    }

    private void clampScroll() {
        int page = visibleProcessRows();
        scroll = Math.max(0, Math.min(scroll, Math.max(0, rows().size() - page)));
    }

    private int visibleProcessRows() {
        return layout == null ? 1 : Math.max(1, (layout.coreHeight - 23) / 16);
    }

    private float rowHeight() { return (layout.coreHeight - 23f) / visibleProcessRows(); }
    private float tableLeft() { return layout.side ? 68 : EDGE; }
    private boolean inTable(float x, float y) {
        return layout != null && layout.cores && x >= tableLeft()
                && x <= WIDTH - EDGE && y >= layout.coreTop && y < layout.ratesTop;
    }

    private void resetTap() { tapped = null; lastIndex = -1; }

    private void rowTap(MotionEvent event) {
        int slot = (int) ((downY - layout.coreTop - 18) / rowHeight());
        int index = Math.round(scroll) + slot;
        if (slot < 0 || slot >= visibleProcessRows() || index >= rows().size()) {
            resetTap();
            return;
        }
        PanelProcesses.Row selected = rows().get(index);
        long gap = event.getEventTime() - lastTap;
        float distance = (float) Math.hypot(downX - lastTapX, downY - lastTapY);
        if (selected.sameTarget(tapped) && lastIndex == index && gap >= 35
                && gap <= ViewConfiguration.getDoubleTapTimeout() && distance < 18) {
            resetTap();
            performClick();
            onRowAction.request(selected, applications);
            return;
        }
        tapped = selected;
        lastIndex = index;
        lastTap = event.getEventTime();
        lastTapX = downX;
        lastTapY = downY;
    }

    private void switchTable(boolean swipe) {
        resetTap();
        float position = (downX - tableLeft()) / (WIDTH - EDGE - tableLeft());
        if (!processMode || swipe || position < .20f) {
            processMode = !processMode;
        } else if (position < .43f) {
            applications = true;
        } else if (position < .76f) {
            applications = false;
        } else {
            return;
        }
        scroll = 0;
        performClick();
        onTableChanged.run();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (scale <= 0 || layout == null) return false;
        float x = event.getX() / scale, y = event.getY() / scale;
        float slop = ViewConfiguration.get(getContext()).getScaledTouchSlop() / scale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!inTable(x, y)) { resetTap(); return false; }
                downX = x; downY = lastY = y;
                tableGesture = true;
                multiTouch = moved = false;
                pendingProcesses = processSample;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                multiTouch = true;
                resetTap();
                return tableGesture;
            case MotionEvent.ACTION_MOVE:
                if (!tableGesture) return false;
                if (Math.abs(y - downY) >= slop || Math.abs(x - downX) >= slop) {
                    moved = true;
                    resetTap();
                }
                if (!moved) return true;
                if (!multiTouch && processMode && Math.abs(y - downY) > Math.abs(x - downX)) {
                    scroll += (lastY - y) / rowHeight();
                    clampScroll();
                    invalidate();
                }
                lastY = y;
                return true;
            case MotionEvent.ACTION_UP:
                if (!tableGesture) return false;
                float dx = x - downX, dy = y - downY;
                boolean swipe = Math.abs(dx) >= Math.max(20, slop) && Math.abs(dx) > Math.abs(dy) * 1.4f;
                boolean tap = !moved && Math.abs(dx) < slop && Math.abs(dy) < slop && inTable(x, y)
                        && event.getEventTime() - event.getDownTime() < ViewConfiguration.getLongPressTimeout();
                tableGesture = false;
                if (!multiTouch && layout.cores && (swipe || (tap && downY < layout.coreTop + 18))) {
                    processSample = pendingProcesses;
                    switchTable(swipe);
                } else {
                    if (!multiTouch && tap && processMode) rowTap(event);
                    else resetTap();
                    processSample = pendingProcesses;
                }
                clampScroll();
                setContentDescription(description());
                invalidate();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (!tableGesture) return false;
                resetTap();
                tableGesture = false;
                processSample = pendingProcesses;
                clampScroll();
                invalidate();
                return true;
            default:
                return tableGesture;
        }
    }

    @Override public boolean performClick() { return super.performClick(); }

    PanelView(Context context) {
        super(context);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setFontFeatureSettings("'tnum' 1");
        pen.setTextAlign(Paint.Align.CENTER);
        setVisibility(GONE);
    }

    void update(PanelReader.Frame frame, RedMagicBridgeReader.State cooler, NetworkDisplayReader.State net,
                String access, boolean mini, int zoom, int maxW, int maxH, EnumSet<DisplayItem> visible) {
        this.frame = frame;
        this.cooler = cooler;
        this.net = net;
        this.access = access;
        this.mini = mini;
        items = visible;
        CpuTemperature source = frame.metrics.cpuSensors;
        layout = new PanelLayout(items, mini, frame.cores.size(), cooler != null,
                source != null && !CpuTemperature.HOT.equals(source.mode));
        if (!layout.cores) {
            tableGesture = false;
            resetTap();
        }
        clampScroll();
        int height = layout.height;
        if (this.zoom != zoom || this.maxW != maxW || this.maxH != maxH || logicalHeight != height) {
            this.zoom = zoom;
            this.maxW = maxW;
            this.maxH = maxH;
            logicalHeight = height;
            requestLayout();
        }
        setContentDescription(description());
        invalidate();
    }

    private String description() {
        MetricReader.Snapshot s = frame.metrics;
        StringBuilder out = new StringBuilder(access);
        if (items.contains(FPS)) out.append(frame.uiFps ? "  UI FPS " : "  FPS ").append(fpsText());
        for (DisplayItem dial : layout.dials)
            out.append("  ").append(dial).append(' ').append(percent(load(dial, s))).append(' ').append(caption(dial, s));
        for (DisplayItem item : layout.summary)
            out.append("  ").append(item.label).append(' ').append(stat(item, s));
        if (layout.cpuComparison) {
            out.append("  HOT ").append(CpuTemperature.degrees(s.cpuSensors.hot))
                    .append("  SRC ").append(CpuTemperature.id(s.cpuSensors.selected));
            if (s.cpuSensors.selected != null) out.append(' ').append(s.cpuSensors.selected.type);
        }
        if (layout.cores) {
            if (processMode) out.append(applications ? "  应用" : "  全部进程")
                    .append("，上下滑动查看 CPU 占用，双击一行确认关闭，点表头切换");
            else out.append("  逐核频率和负载，点击表头切换进程");
        }
        if (layout.battery && items.contains(VOLTAGE)) out.append("  电压 ").append(decimal(s.volts, "%.2f V"));
        if (layout.battery && items.contains(POWER)) out.append("  功率 ").append(watts(s));
        if (layout.disk) out.append("  读 ").append(speed(frame.readBps)).append("  写 ").append(speed(frame.writeBps));
        if (layout.network && items.contains(DOWN)) out.append("  下载 ").append(speed(net.downBytesPerSec));
        if (layout.network && items.contains(UP)) out.append("  上传 ").append(speed(net.upBytesPerSec));
        if (layout.cooler) out.append("  背夹 ").append(temp(cooler.clampTempC));
        return out.append(mini ? "  单击展开" : "  单击收起").toString();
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
        int count = layout.dials.size(), index = 0;
        for (DisplayItem item : layout.dials) {
            float x = layout.side ? 32 : 2 + (WIDTH - 4) * (index + .5f) / count;
            float y = layout.side ? PanelLayout.HEADER + layout.detailsHeight * (index + .5f) / count - 6 : 54;
            dial(c, x, y, item.name(), load(item, s), caption(item, s), color(item));
            index++;
        }
        if (layout.detailsHeight > 0) details(c, s);
        if (layout.cooler) coolerRow(c, layout.height - 14);
        c.restore();
    }

    private static int color(DisplayItem item) {
        return switch (item) {
            case CPU, CPU_TEMP -> MINT;
            case GPU, GPU_TEMP -> BLUE;
            case BAT -> GOLD;
            default -> LILAC;
        };
    }

    private static float load(DisplayItem item, MetricReader.Snapshot s) {
        return switch (item) {
            case CPU -> s.cpuUsage;
            case GPU -> s.gpuUsage;
            case BAT -> s.batteryLevel;
            default -> s.memUsage;
        };
    }

    private String caption(DisplayItem item, MetricReader.Snapshot s) {
        return switch (item) {
            case CPU -> decimal(s.cpuFreqMHz / 1000f, "%.2f GHz");
            case GPU -> Float.isFinite(s.gpuFreqMHz) ? decimal(s.gpuFreqMHz, "%.0f MHz")
                    : items.contains(GPU_TEMP) ? temp(s.gpuTempC) : NA;
            case BAT -> temp(s.batteryTempC);
            default -> !mini && Float.isFinite(frame.ddrMHz) ? fmt("%.0f MHz", frame.ddrMHz)
                    : s.memTotalBytes > 0 ? fmt("%.1f GiB", s.memUsedBytes / 1073741824.0) : NA;
        };
    }

    private static String stat(DisplayItem item, MetricReader.Snapshot s) {
        return switch (item) {
            case CPU_TEMP -> temp(s.cpuTempC);
            case GPU_TEMP -> temp(s.gpuTempC);
            case DDR -> temp(s.ddrC);
            default -> s.memTotalBytes <= 0 ? NA : fmt("%.1f/%.1fG",
                    s.memUsedBytes / 1073741824.0, s.memTotalBytes / 1073741824.0);
        };
    }

    static String watts(MetricReader.Snapshot s) {
        String value = s.powerText();
        return NA.equals(value) ? NA : value + " W";
    }

    private String fpsText() {
        return Float.isFinite(frame.fps) ? (frame.fpsHeld ? "~" : "") + fmt("%.1f", frame.fps) : frame.fpsHint;
    }

    private void header(Canvas c) {
        line(c, 10, 14, 14, 14, 1.7f, MINT);
        line(c, 14, 14, 17, 8, 1.7f, MINT);
        line(c, 17, 8, 21, 19, 1.7f, MINT);
        line(c, 21, 19, 24, 13, 1.7f, MINT);
        line(c, 24, 13, 28, 13, 1.7f, MINT);
        label(c, OverlayMonitorService.DEVICE.label, 30, 64, 13.5f, 12, INK, true);
        int accent = access.equals("ROOT") ? MINT : access.equals("APP") ? BLUE : GOLD;
        if (items.contains(FPS)) {
            label(c, access, 65, 125, 13.5f, 9.5f, accent, true);
            label(c, frame.uiFps ? "UI FPS" : "FPS", 127, 162, 13.5f, 9, frame.uiFps ? BLUE : SUB, true);
            boolean hasFps = Float.isFinite(frame.fps);
            label(c, fpsText(), 164, 202, 13.5f, hasFps ? 12.5f : 9.5f, hasFps ? INK : SUB, true);
        } else label(c, access, 132, 202, 13.5f, 9.5f, accent, true);
        int direction = mini ? 1 : -1;
        line(c, 212, 14 - 2 * direction, 216, 14 + 2 * direction, 1.5f, SUB);
        line(c, 216, 14 + 2 * direction, 220, 14 - 2 * direction, 1.5f, SUB);
        line(c, EDGE, 26, WIDTH - EDGE, 26, .8f, RULE);
    }

    private void dial(Canvas c, float x, float y, String name, float pct, String caption, int color) {
        float radius = mini ? 19.5f : 18.8f;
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
        label(c, caption, x - 26, x + 26, y + (mini ? 30 : 28), 9.6f, SUB, false);
    }

    private void details(Canvas c, MetricReader.Snapshot s) {
        float left = layout.side ? 68 : EDGE, right = WIDTH - EDGE;
        if (layout.side) line(c, 62, 32, 62, layout.detailTop + layout.detailsHeight - 4, .7f, RULE);
        int index = 0;
        for (DisplayItem item : layout.summary) {
            boolean single = index % 2 == 0 && index + 1 == layout.summary.size();
            float mid = (left + right) / 2;
            float x = index % 2 == 0 ? left : mid + 1;
            float end = single || index % 2 == 1 ? right : mid - 1;
            float y = layout.detailTop + 12 + (index / 2) * 17;
            String title = switch (item) {
                case CPU_TEMP -> "CPU";
                case GPU_TEMP -> "GPU";
                case MEMORY -> "RAM";
                default -> "DDR";
            };
            label(c, title, x, x + 24, y, 9.2f, color(item), true);
            label(c, stat(item, s), x + 25, end, y, item == MEMORY ? 10.5f : 11.3f, INK, item != MEMORY);
            index++;
        }
        if (layout.cpuComparison) {
            float mid = (left + right) / 2;
            float y = layout.detailTop + 12 + ((index + 1) / 2) * 17;
            label(c, "HOT", left, left + 24, y, 9.2f, GOLD, true);
            label(c, CpuTemperature.degrees(s.cpuSensors.hot), left + 25, mid - 1, y, 11.3f, INK, true);
            label(c, "SRC", mid + 1, mid + 25, y, 9.2f, MINT, true);
            label(c, CpuTemperature.id(s.cpuSensors.selected), mid + 26, right, y, 10.5f, INK, false);
        }
        if (layout.cores) {
            if (processMode) processRows(c, left); else cpuRows(c, left);
        }
        if (!layout.battery && !layout.disk && !layout.network) return;
        if (layout.ratesTop > layout.detailTop) line(c, left, layout.ratesTop, right, layout.ratesTop, .75f, RULE);
        float y = layout.ratesTop + 12;
        if (layout.battery) {
            label(c, "BAT", left, left + 25, y, 9.2f, GOLD, true);
            boolean both = items.contains(VOLTAGE) && items.contains(POWER);
            float mid = (left + 25 + right) / 2;
            if (items.contains(VOLTAGE))
                label(c, decimal(s.volts, "%.2f V"), left + 27, both ? mid : right, y, 11, INK, false);
            if (items.contains(POWER))
                label(c, watts(s), both ? mid : left + 27, right, y, 11, INK, true);
            y += 17;
        }
        if (layout.disk) {
            rates(c, left, y, frame.storage, "读", "写", frame.readBps, frame.writeBps);
            y += 17;
        }
        if (layout.network) rates(c, left, y, "NET", items.contains(DOWN) ? "↓" : null,
                items.contains(UP) ? "↑" : null, net.downBytesPerSec, net.upBytesPerSec);
    }

    private void coolerRow(Canvas c, float y) {
        line(c, 10, y - 10, 222, y - 10, .75f, RULE);
        label(c, "背夹", 6, 55, y, 9, BLUE, true);
        label(c, temp(cooler.clampTempC), 58, 104, y, 10.5f, INK, false);
        label(c, cooler.fanRpm + " RPM", 106, 168, y, 10.5f, INK, false);
        label(c, decimal(cooler.powerW, "%.1f W"), 170, 223, y, 10.5f, INK, false);
    }

    private void cpuRows(Canvas c, float left) {
        boolean inst = items.contains(INSTRUCTIONS) && !frame.instructions.isEmpty();
        float edge = inst ? 182 : 223;
        float top = layout.coreTop;
        if (!layout.summary.isEmpty()) line(c, left, top, 222, top, .75f, RULE);
        label(c, "核⇄", left, left + 16, top + 10, 8.7f, MINT, true);
        label(c, "MHz", left + 17, left + 51, top + 10, 8.7f, FAINT, true);
        label(c, "负载", left + 54, edge, top + 10, 8.7f, FAINT, true);
        if (inst) label(c, "M 指令/s", 184, 223, top + 10, 8.5f, FAINT, true);
        float row = (layout.coreHeight - 23f) / Math.max(1, frame.cores.size());
        if (frame.cores.isEmpty()) label(c, "逐核数据不可用", left, 222, top + 18 + row / 2, 10, FAINT, false);
        int index = 0;
        String policy = null;
        boolean alternate = false;
        for (CpuDiagnostics.Core core : frame.cores.values()) {
            float y = top + 18 + (index++ + .5f) * row;
            if (policy != null && !policy.equals(core.policy)) alternate = !alternate;
            policy = core.policy;
            int color = alternate ? BLUE : MINT;
            boolean off = "0".equals(core.online);
            label(c, Integer.toString(core.id), left, left + 16, y, 9.6f, color, true);
            label(c, off ? "离线" : core.cur <= 0 ? NA : Long.toString(Math.round(core.cur / 1000.0)),
                    left + 17, left + 51, y, 10.6f, INK, false);
            float load = off ? Float.NaN : frame.loads.getOrDefault(core.id, Float.NaN);
            float start = left + 56, end = edge - 34;
            line(c, start, y, end, y, 3.8f, TRACK);
            if (Float.isFinite(load) && load > 0)
                line(c, start, y, start + (end - start) * load / 100, y, 3.8f, color);
            label(c, percent(load), edge - 30, edge, y, 10.1f, INK, false);
            if (inst) label(c, off ? NA : decimal(frame.instructions.getOrDefault(core.id, Float.NaN), "%.0f"),
                    185, 223, y, 9.8f, SUB, false);
        }
    }

    private void processRows(Canvas c, float left) {
        float top = layout.coreTop, right = WIDTH - EDGE, width = right - left;
        if (!layout.summary.isEmpty()) line(c, left, top, right, top, .75f, RULE);
        float a = left + width * .20f, b = left + width * .43f, d = left + width * .76f;
        label(c, "逐核", left, a, top + 9, 9.5f, SUB, true);
        label(c, "应用", a, b, top + 9, 10.2f, applications ? MINT : SUB, true);
        label(c, "全部进程", b, d, top + 9, 10.2f, applications ? SUB : MINT, true);
        line(c, (applications ? a : b) + 5, top + 16, (applications ? b : d) - 5, top + 16, 1.5f, MINT);
        String suffix = processSample == null ? "" : !processSample.root ? "局部" :
                "兼容".equals(processSample.source) ? "兼容" : "";
        label(c, suffix.isEmpty() ? "CPU%" : suffix + " %", d, right, top + 9, 8.9f, FAINT, true);
        java.util.List<PanelProcesses.Row> rows = rows();
        if (rows.isEmpty()) {
            String msg = processSample == null ? "读取进程中…" : processSample.rows.isEmpty()
                    ? processSample.source : "未识别应用，点全部进程";
            label(c, msg, left, right, top + Math.min(40, layout.coreHeight - 11), 10, FAINT, false);
            return;
        }
        int visible = visibleProcessRows(), count = rows.size();
        float row = rowHeight();
        int first = Math.min(Math.round(scroll), Math.max(0, count - visible));
        c.save();
        c.clipRect(left, top + 18, right, layout.ratesTop - 2);
        for (int i = first; i < Math.min(first + visible, count); i++) {
            PanelProcesses.Row process = rows.get(i);
            float y = top + 18 + (i - first + .5f) * row;
            float nameLeft = left + (applications ? 2 : 32);
            if (!applications) label(c, Integer.toString(process.pid), left, left + 29, y, 8.7f, BLUE, true);
            pen.setTypeface(medium);
            pen.setTextSize(10.5f);
            String display = process.name;
            if (applications && process.count > 1) display += " ×" + process.count;
            float nameWidth = right - nameLeft - 46;
            if (pen.measureText(display) > nameWidth) {
                int end = pen.breakText(display, true, Math.max(1, nameWidth - pen.measureText("…")), null);
                display = display.substring(0, Math.max(0, end)) + "…";
            }
            float nameEnd = nameLeft + Math.min(nameWidth, pen.measureText(display));
            label(c, display, nameLeft, nameEnd, y, 10.5f, INK, false);
            label(c, decimal(process.cpu, "%.1f%%"), right - 44, right - 4, y, 10.2f, INK, true);
        }
        if (count > visible) {
            float trackTop = top + 18, trackBottom = layout.ratesTop - 4;
            float thumb = Math.max(10, (trackBottom - trackTop) * visible / count);
            float y = trackTop + (trackBottom - trackTop - thumb) * first / (count - visible);
            line(c, right - 1, trackTop, right - 1, trackBottom, 1.2f, TRACK);
            line(c, right - 1, y, right - 1, y + thumb, 1.8f, MINT);
        }
        c.restore();
    }

    private void rates(Canvas c, float left, float y, String title, String first, String second,
                       double down, double up) {
        float start = left + 27, right = WIDTH - EDGE, mid = (start + right) / 2;
        label(c, title, left, left + 25, y, 9.2f, SUB, true);
        if (first != null) {
            label(c, first, start, start + 12, y, 10, MINT, true);
            label(c, speed(down), start + 13, second == null ? right : mid - 2, y, 10.2f, INK, false);
        }
        if (second != null) {
            float x = first == null ? start : mid + 1;
            label(c, second, x, x + 12, y, 10, BLUE, true);
            label(c, speed(up), x + 13, right, y, 10.2f, INK, false);
        }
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
