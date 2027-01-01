package com.ppt.k90monitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import static com.ppt.k90monitor.CpuDiagnostics.Zone;

/** One scan shared by the overlay, its source selector and the hotspot comparison. */
final class CpuTemperature {
    static final String KEY = "cpu_temperature_source";
    static final String MIDDLE = "middle";
    static final String HOT = "hot";
    private static final Pattern CORE = Pattern.compile("cpu(?:[-_]?\\d+){1,3}(?:[-_](?:usr|therm|sensor))?",
            Pattern.CASE_INSENSITIVE);

    final List<Zone> sensors;
    final Zone middle, hot, selected;
    final String mode;
    final long sampledAt;

    static String defaultMode(CutoutLayout.Device device) {
        return device == CutoutLayout.Device.K100_PRO_MAX ? MIDDLE : HOT;
    }

    CpuTemperature(CpuDiagnostics.Reading reading, String mode) {
        sampledAt = System.currentTimeMillis();
        this.mode = mode;
        ArrayList<Zone> all = new ArrayList<>(), cores = new ArrayList<>();
        for (Zone zone : reading.zones) {
            if (!CpuDiagnostics.cpuZone(zone.type)) continue;
            all.add(zone);
            if (Float.isFinite(zone.temp) && CORE.matcher(zone.type).matches()) cores.add(zone);
        }
        sensors = Collections.unmodifiableList(all);
        hot = reading.hottestCpu();
        // Keep a raw reading even for an even number of probes. Do not average
        // unrelated components, interpolate, or apply a fixed calibration offset.
        cores.sort(Comparator.comparingDouble(z -> z.temp));
        middle = cores.isEmpty() ? null : cores.get(cores.size() / 2);
        selected = resolve(mode);
    }

    Zone resolve(String choice) {
        if (HOT.equals(choice)) return hot;
        if (MIDDLE.equals(choice)) return middle;
        for (Zone z : sensors) {
            if (Float.isFinite(z.temp) && key(z).equals(choice)) return z;
        }
        return null;
    }

    // Prefer the kernel's name over a zone number, which can change after reboot.
    // If a driver repeats a name, require both identifiers and never guess.
    String key(Zone zone) {
        String name = zone.type.toLowerCase(Locale.ROOT);
        for (Zone other : sensors) {
            if (other != zone && name.equalsIgnoreCase(other.type)) return name + "@" + id(zone);
        }
        return name;
    }

    static String id(Zone z) {
        if (z == null) return "—";
        int at = z.path.lastIndexOf("thermal_zone");
        return at < 0 ? z.type : "TZ" + z.path.substring(at + "thermal_zone".length());
    }

    static String label(String mode) {
        if (MIDDLE.equals(mode)) return "核心中间读数";
        if (HOT.equals(mode)) return "最高温度";
        return mode;
    }

    static String degrees(Zone zone) {
        return zone != null && Float.isFinite(zone.temp) ? String.format(Locale.US, "%.1f°C", zone.temp) : "—";
    }
}
