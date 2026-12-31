package com.ppt.k90monitor;

import org.junit.Test;

import java.util.EnumSet;

import static com.ppt.k90monitor.DisplayItem.*;
import static com.ppt.k90monitor.OverlayMonitorService.MODE_TEMP;
import static com.ppt.k90monitor.OverlayMonitorService.readout;
import static org.junit.Assert.*;

public class ThermalReadoutTest {
    private static CpuDiagnostics.Zone zone(String name, int raw) {
        return new CpuDiagnostics.Zone("", name, Integer.toString(raw), "APP");
    }

    @Test public void k100CoreSensorsWinOverProtectionSettingsAndCache() {
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(zone("cpu-hw-trip-0", 95000));
        hw.zones.add(new CpuDiagnostics.Zone("", "CPU_HW_TRIP_1", "105000", "ROOT"));
        hw.zones.add(zone("cpullc-0-0", 28000));
        hw.zones.add(zone("cpu-threshold-0", 99000));
        hw.zones.add(zone("cpu-0-0-0", 20100));
        hw.zones.add(zone("cpu-0-4-1", 22400));
        hw.zones.add(zone("cpu-1-0-0", 20500));
        hw.zones.add(zone("gpu-0-0", 20800));
        hw.zones.add(zone("gpu-hw-trip-1", 105000));
        hw.zones.add(zone("ddr", 21200));
        hw.zones.add(zone("ddr-limit", 98000));
        hw.zones.add(zone("ddr_trip", 94000));
        assertEquals("cpu-0-4-1", hw.hottestCpu().type);
        assertEquals("95000", hw.zones.get(0).raw);
        assertTrue(Float.isNaN(hw.zones.get(0).temp));
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.addHardware(hw);
        assertEquals(22.4f, s.cpuTempC, .01f);
        assertEquals(20.8f, s.gpuTempC, .01f);
        assertEquals(21.2f, s.ddrC, .01f);
    }

    @Test public void missingCoreDoesNotSubstituteBatteryAndActualHighTemperatureIsKept() {
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.batteryTempC = 34;
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(zone("cpu-hw-trip-0", 105000));
        hw.zones.add(zone("cpu0", 85)); // Nonstandard units.
        hw.zones.add(zone("GPU", 42000));
        s.addHardware(hw);
        assertNull(hw.hottestCpu());
        assertTrue(Float.isNaN(s.cpuTempC));
        assertEquals("—", readout(s, new NetworkDisplayReader.State(), 12, defaults(MODE_TEMP)).temperature);
        hw.zones.add(zone("cpu7", 95000));
        s.addHardware(hw);
        assertEquals(95, s.cpuTempC, 0);
        hw.zones.add(zone("cpu-0-4-1", 105000));
        s.addHardware(hw);
        assertEquals(105, s.cpuTempC, 0);
        assertEquals(105, hw.hottestCpu().temp, 0);
    }

    @Test public void compactUsesOneTemperatureAndSignedBatteryWatts() {
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.cpuTempC = 22.4f;
        s.gpuTempC = 20.8f;
        s.batteryTempC = 14.1f;
        s.ddrC = 21.2f;
        s.volts = 4;
        s.microamps = 387500;
        s.flow = PanelCounters.Flow.DISCHARGING;
        s.cpuFreqMHz = 883;
        NetworkDisplayReader.State n = new NetworkDisplayReader.State();
        n.downBytesPerSec = 314;
        n.upBytesPerSec = 3994;
        assertEquals("CPU 0.88 GHz PWR -1.55 W\nTEMP 22.4°C NET ↓314B ↑3.9K",
                readout(s, n, Float.NaN, defaults(MODE_TEMP)).text());
        assertEquals("GPU 20.8°C", readout(s, n, -15, EnumSet.of(GPU_TEMP)).text());
        assertEquals("DDR 21.2°C", readout(s, n, -15, EnumSet.of(DDR)).text());
        assertEquals("BAT 14.1°C", readout(s, n, -15, EnumSet.of(BAT_TEMP)).text());
        assertEquals("NET ↑3.9K", readout(s, n, -15, EnumSet.of(UP)).text());
        s.flow = PanelCounters.Flow.CHARGING;
        assertEquals("PWR +1.55 W", readout(s, n, Float.NaN, EnumSet.of(POWER)).text());
        s.flow = PanelCounters.Flow.UNKNOWN;
        assertEquals("PWR —", readout(s, n, Float.NaN, EnumSet.of(POWER)).text());
        s.microamps = 0;
        assertEquals("PWR 0.00 W", readout(s, n, Float.NaN, EnumSet.of(POWER)).text());
    }
}
