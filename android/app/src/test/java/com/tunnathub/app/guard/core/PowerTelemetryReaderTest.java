package com.tunnathub.app.guard.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

public final class PowerTelemetryReaderTest {
    @Test
    public void preservesRc701SignedCurrentAndPower() {
        FakeSource source = completeSource();

        PowerTelemetry value = new PowerTelemetryReader(source).read();

        assertEquals("81%", value.capacityText());
        assertEquals("充电中", value.stateText());
        assertEquals("7.883 V", value.voltageText());
        assertEquals("-0.158 A", value.currentText());
        assertEquals("-1.25 W", value.powerText());
        assertEquals("7.883V  -0.158A  -1.25W  24.7°C", value.statusBarText());
        assertEquals("24.7 °C", value.temperatureText());
        assertEquals("电流", value.currentLabelText());
        assertEquals("功率", value.powerLabelText());
    }

    @Test
    public void labelsDoNotDuplicateSignedDirection() {
        FakeSource source = completeSource().put("status", "Discharging");

        PowerTelemetry value = new PowerTelemetryReader(source).read();

        assertEquals("放电中", value.stateText());
        assertEquals("电流", value.currentLabelText());
        assertEquals("功率", value.powerLabelText());
    }

    @Test
    public void oneMissingNodeDoesNotHideOtherValues() {
        FakeSource source = completeSource().fail("current_now");

        PowerTelemetry value = new PowerTelemetryReader(source).read();

        assertEquals("暂不可用", value.currentText());
        assertEquals("暂不可用", value.powerText());
        assertEquals("7.883V  --A  --W  24.7°C", value.statusBarText());
        assertEquals("7.883 V", value.voltageText());
        assertEquals("24.7 °C", value.temperatureText());
    }

    @Test
    public void malformedNumberOnlyInvalidatesItsDependentFields() {
        FakeSource source = completeSource().put("voltage_now", "invalid");

        PowerTelemetry value = new PowerTelemetryReader(source).read();

        assertEquals("暂不可用", value.voltageText());
        assertEquals("暂不可用", value.powerText());
        assertEquals("-0.158 A", value.currentText());
    }

    @Test
    public void missingTemperatureUsesCompactPlaceholderInStatusBar() {
        PowerTelemetry value = new PowerTelemetryReader(
                completeSource().fail("temp")).read();

        assertEquals("7.883V  -0.158A  -1.25W  --°C", value.statusBarText());
    }

    private static FakeSource completeSource() {
        return new FakeSource()
                .put("capacity", "81")
                .put("status", "Charging")
                .put("voltage_now", "7883000")
                .put("current_now", "-158000")
                .put("temp", "247");
    }

    private static final class FakeSource implements PowerValueSource {
        private final Map<String, String> values = new HashMap<>();
        private final Map<String, Boolean> failures = new HashMap<>();

        private FakeSource put(String name, String value) {
            values.put(name, value);
            return this;
        }

        private FakeSource fail(String name) {
            failures.put(name, true);
            return this;
        }

        @Override
        public String read(String path) throws IOException {
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (failures.containsKey(name)) {
                throw new IOException("missing " + name);
            }
            return values.get(name);
        }
    }
}
