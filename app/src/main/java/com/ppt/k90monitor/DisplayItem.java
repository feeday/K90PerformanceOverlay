package com.ppt.k90monitor;

import android.content.SharedPreferences;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static com.ppt.k90monitor.OverlayMonitorService.MODE_PANEL;
import static com.ppt.k90monitor.OverlayMonitorService.MODE_TEMP;

/** Per-mode choices. Persist names, never the positions of the checkboxes. */
enum DisplayItem {
    CPU("CPU 环 · 占用和频率"), GPU("GPU 环 · 负载和频率或温度"),
    BAT("电池环 · 电量和温度"), RAM("内存环 · 占用和容量或频率"),
    LOAD("CPU 占用"), CLOCK("CPU 频率"),
    CPU_TEMP("CPU 温度"), GPU_TEMP("GPU 温度"), BAT_TEMP("电池温度"),
    MEMORY("内存用量"), DDR("DDR 温度"),
    CORES("逐核频率和负载 / 应用 / 全部进程"), INSTRUCTIONS("逐核指令数（有数据时）"),
    VOLTAGE("电池电压"), POWER("电池功率"), DISK("存储读写"),
    DOWN("↓ 下载速度"), UP("↑ 上传速度"), FPS("帧率 FPS"),
    COOLER("红魔背夹（有数据时）"), CHAT("对话输入条和语音发送"), FTP("FTP 开关和传输信息");

    final String label;
    DisplayItem(String label) { this.label = label; }

    static EnumSet<DisplayItem> choices(String mode) {
        if (MODE_TEMP.equals(mode)) return EnumSet.of(CLOCK, CPU_TEMP, GPU_TEMP, BAT_TEMP, DDR, POWER, DOWN, UP, COOLER);
        if (MODE_PANEL.equals(mode)) return EnumSet.of(CPU, GPU, BAT, RAM, CPU_TEMP, GPU_TEMP, MEMORY,
                DDR, CORES, INSTRUCTIONS, VOLTAGE, POWER, DISK, DOWN, UP, FPS, COOLER, CHAT, FTP);
        return EnumSet.of(LOAD, CLOCK, CPU_TEMP, GPU_TEMP, BAT_TEMP, MEMORY, DDR, POWER, DOWN, UP, COOLER, FTP);
    }

    static EnumSet<DisplayItem> defaults(String mode) {
        EnumSet<DisplayItem> items = choices(mode);
        if (MODE_TEMP.equals(mode)) {
            items.removeAll(temperatures());
            items.add(CPU_TEMP);
        } else if (!MODE_PANEL.equals(mode)) items.remove(DDR);
        return items;
    }

    static EnumSet<DisplayItem> temperatures() {
        return EnumSet.of(CPU_TEMP, GPU_TEMP, BAT_TEMP, DDR);
    }

    static DisplayItem temperatureSource(EnumSet<DisplayItem> items) {
        for (DisplayItem item : temperatures()) if (items.contains(item)) return item;
        return null;
    }

    static String key(String mode) { return "visible_items_" + mode; }

    static boolean usable(EnumSet<DisplayItem> items) {
        // The cooler and instruction count are conditional on other data.
        for (DisplayItem item : items)
            if (item != COOLER && item != INSTRUCTIONS && item != FTP) return true;
        return false;
    }

    static EnumSet<DisplayItem> read(SharedPreferences prefs, String mode) {
        Set<String> saved = prefs.getStringSet(key(mode), null);
        if (saved == null) return defaults(mode);
        EnumSet<DisplayItem> items = choices(mode);
        items.removeIf(item -> !saved.contains(item.name()));
        if (MODE_TEMP.equals(mode)) {
            // Older versions allowed multiple inputs for the combined temperature.
            DisplayItem source = temperatureSource(items);
            if (source != null) {
                items.removeAll(temperatures());
                items.add(source);
            }
        }
        return usable(items) ? items : defaults(mode);
    }

    static void save(SharedPreferences prefs, String mode, EnumSet<DisplayItem> items) {
        Set<String> names = new HashSet<>();
        for (DisplayItem item : items) names.add(item.name());
        prefs.edit().putStringSet(key(mode), names).apply();
    }
}
