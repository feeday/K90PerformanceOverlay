package com.ppt.k90monitor;

import java.util.EnumSet;

import static com.ppt.k90monitor.DisplayItem.*;

/** Logical coordinates shared by measurement and drawing. All rows are optional. */
final class PanelLayout {
    static final int HEADER = 26, RING_ROW = 66;
    final EnumSet<DisplayItem> dials = EnumSet.of(CPU, GPU, BAT, RAM);
    final EnumSet<DisplayItem> summary = EnumSet.of(CPU_TEMP, GPU_TEMP, MEMORY, DDR);
    final boolean side, cores, battery, disk, network, cooler, cpuComparison;
    final int detailTop, detailsHeight, coreTop, coreHeight, ratesTop, height;

    PanelLayout(EnumSet<DisplayItem> items, boolean mini, int coreCount, boolean liveCooler) {
        this(items, mini, coreCount, liveCooler, false);
    }

    PanelLayout(EnumSet<DisplayItem> items, boolean mini, int coreCount, boolean liveCooler, boolean compare) {
        dials.retainAll(items);
        summary.retainAll(items);
        // With all dials disabled, keep the selected short readings in the folded view.
        boolean details = !mini || dials.isEmpty();
        if (!details) summary.clear();
        cores = !mini && items.contains(CORES);
        battery = details && (items.contains(VOLTAGE) || items.contains(POWER));
        disk = details && items.contains(DISK);
        network = details && (items.contains(DOWN) || items.contains(UP));
        cooler = !mini && liveCooler && items.contains(COOLER);

        cpuComparison = compare && summary.contains(CPU_TEMP);
        int stats = summary.isEmpty() ? 0 : 4 + 17 * ((summary.size() + 1) / 2 + (cpuComparison ? 1 : 0));
        int table = cores ? 23 + Math.max(1, coreCount) * 15 : 0;
        int rows = (battery ? 1 : 0) + (disk ? 1 : 0) + (network ? 1 : 0);
        int bottom = rows == 0 ? 0 : 5 + 17 * rows;
        int natural = stats + table + bottom;
        int count = dials.size();
        // A tall table gets a dial column. Short selections put the dials in a row
        // and give the readings the whole width. Never leave a phantom column.
        side = count > 0 && natural >= count * (cores ? 44 : 58) && natural <= count * 125;
        detailTop = HEADER + (side || count == 0 ? 0 : RING_ROW);
        detailsHeight = side ? Math.max(natural, count * 59) : natural;
        coreTop = detailTop + stats;
        coreHeight = cores ? table + detailsHeight - natural : 0;
        ratesTop = coreTop + coreHeight;
        height = detailTop + detailsHeight + (cooler ? 20 : 0) + 4;
    }
}
