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
        s.addHardware(hw, CpuTemperature.HOT);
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
        s.addHardware(hw, CpuTemperature.HOT);
        assertNull(hw.hottestCpu());
        assertTrue(Float.isNaN(s.cpuTempC));
        assertEquals("—", readout(s, new NetworkDisplayReader.State(), 12, defaults(MODE_TEMP)).temperature);
        hw.zones.add(zone("cpu7", 95000));
        s.addHardware(hw, CpuTemperature.HOT);
        assertEquals(95, s.cpuTempC, 0);
        hw.zones.add(zone("cpu-0-4-1", 105000));
        s.addHardware(hw, CpuTemperature.HOT);
        assertEquals(105, s.cpuTempC, 0);
        assertEquals(105, hw.hottestCpu().temp, 0);
    }

    private static CpuDiagnostics.Zone probe(int id, String name, int milliC) {
        return new CpuDiagnostics.Zone("/sys/class/thermal/thermal_zone" + id, name,
                Integer.toString(milliC), "APP");
    }

    @Test public void k100UsesAnActualMiddleProbeWhilePreservingHotspotAndCompactValue() {
        assertEquals(CpuTemperature.MIDDLE, CpuTemperature.defaultMode(CutoutLayout.Device.K100_PRO_MAX));
        assertEquals(CpuTemperature.HOT, CpuTemperature.defaultMode(CutoutLayout.Device.K90));
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(probe(6, "cpu-0-0-1", 41000));
        hw.zones.add(probe(8, "cpu-0-1-1", 37000));
        hw.zones.add(probe(7, "cpu-0-1-0", 38000));
        hw.zones.add(probe(5, "cpu-0-0-0", 39500));
        hw.zones.add(probe(2, "cpullc-0-0", 55000));
        hw.zones.add(probe(70, "cpu-hw-trip-0", 95000));
        hw.zones.add(probe(77, "cpu-freq", 105000));
        hw.zones.add(probe(42, "gpu", 51000));
        hw.zones.add(probe(43, "ddr", 57000));
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.addHardware(hw, CpuTemperature.MIDDLE);
        assertEquals(39.5f, s.cpuTempC, 0);
        assertEquals(4, s.cpuSensors.sensors.size());
        assertSame(hw.zones.get(3), s.cpuSensors.selected);
        assertEquals("TZ5", CpuTemperature.id(s.cpuSensors.selected));
        assertEquals(41f, s.cpuSensors.hot.temp, 0);
        assertEquals("39.5", readout(s, new NetworkDisplayReader.State(), -12, defaults(MODE_TEMP)).temperature);
        hw.zones.add(probe(10, "cpu-0-2-1", 105000));
        s.addHardware(hw, CpuTemperature.MIDDLE);
        assertEquals(39.5f, s.cpuTempC, 0);
        assertEquals(105f, hw.hottestCpu().temp, 0);
        s.addHardware(hw, CpuTemperature.HOT);
        assertEquals(105f, s.cpuTempC, 0);
    }

    @Test public void fixedProbeSurvivesZoneRenumberingButDoesNotSwitchWhenMissing() {
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(probe(5, "cpu-0-0-0", 33500));
        hw.zones.add(probe(6, "cpu-0-0-1", 39700));
        MetricReader.Snapshot s = new MetricReader.Snapshot();
        s.addHardware(hw, "cpu-0-0-0");
        assertEquals(33.5f, s.cpuTempC, 0);
        hw.zones.set(0, probe(70, "CPU-0-0-0", 41500));
        s.addHardware(hw, "cpu-0-0-0");
        assertEquals("TZ70", CpuTemperature.id(s.cpuSensors.selected));
        assertEquals(41.5f, s.cpuTempC, 0);
        hw.zones.set(0, probe(70, "cpu-0-0-0", 0));
        s.addHardware(hw, "cpu-0-0-0");
        assertTrue(Float.isNaN(s.cpuTempC));
        assertEquals(39.7f, s.cpuSensors.hot.temp, .01);
        hw.zones.clear();
        hw.zones.add(probe(5, "cpu-hw-trip-0", 95000));
        s.addHardware(hw, "cpu-0-0-0");
        assertTrue(Float.isNaN(s.cpuTempC));
        assertNull(s.cpuSensors.hot);
    }

    @Test public void duplicateNamesNeedZoneIdentityAndUnknownNamesNeverEnterTheMiddle() {
        CpuDiagnostics.Reading hw = new CpuDiagnostics.Reading();
        hw.zones.add(probe(13, "cpu-therm", 34000));
        hw.zones.add(probe(14, "cpu-therm", 54000));
        CpuTemperature scan = new CpuTemperature(hw, CpuTemperature.MIDDLE);
        assertNull(scan.selected);
        assertNull(scan.resolve("cpu-therm"));
        assertEquals("cpu-therm@TZ13", scan.key(hw.zones.get(0)));
        assertEquals(34f, scan.resolve("cpu-therm@TZ13").temp, 0);
        assertEquals(54f, scan.resolve(CpuTemperature.HOT).temp, 0);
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
