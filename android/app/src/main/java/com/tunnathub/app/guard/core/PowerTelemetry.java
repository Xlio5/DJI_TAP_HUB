package com.tunnathub.app.guard.core;

import java.util.Locale;

public final class PowerTelemetry {
    private static final String UNAVAILABLE = "暂不可用";

    private final Integer capacityPercent;
    private final String status;
    private final Long voltageMicrovolts;
    private final Long currentMicroamps;
    private final Integer temperatureDeciCelsius;

    PowerTelemetry(Integer capacityPercent, String status, Long voltageMicrovolts,
                   Long currentMicroamps, Integer temperatureDeciCelsius) {
        this.capacityPercent = capacityPercent;
        this.status = status;
        this.voltageMicrovolts = voltageMicrovolts;
        this.currentMicroamps = currentMicroamps;
        this.temperatureDeciCelsius = temperatureDeciCelsius;
    }

    public String capacityText() {
        return capacityPercent == null ? UNAVAILABLE : capacityPercent + "%";
    }

    public String stateText() {
        if (status == null || status.isEmpty()) {
            return UNAVAILABLE;
        }
        if ("Charging".equalsIgnoreCase(status)) {
            return "充电中";
        }
        if ("Discharging".equalsIgnoreCase(status)) {
            return "放电中";
        }
        if ("Full".equalsIgnoreCase(status)) {
            return "已充满";
        }
        if ("Not charging".equalsIgnoreCase(status)) {
            return "未充电";
        }
        return status;
    }

    public String voltageText() {
        return voltageMicrovolts == null ? UNAVAILABLE
                : String.format(Locale.CHINA, "%.3f V", voltageMicrovolts / 1_000_000d);
    }

    public String currentText() {
        return currentMicroamps == null ? UNAVAILABLE
                : String.format(Locale.CHINA, "%.3f A",
                currentMicroamps / 1_000_000d);
    }

    public String powerText() {
        if (voltageMicrovolts == null || currentMicroamps == null) {
            return UNAVAILABLE;
        }
        double watts = (double) voltageMicrovolts * currentMicroamps
                / 1_000_000_000_000d;
        return String.format(Locale.CHINA, "%.2f W", watts);
    }

    public String statusBarText() {
        String voltage = voltageMicrovolts == null ? "--V"
                : String.format(Locale.CHINA, "%.3fV", voltageMicrovolts / 1_000_000d);
        String current = currentMicroamps == null ? "--A"
                : String.format(Locale.CHINA, "%.3fA", currentMicroamps / 1_000_000d);
        String power = voltageMicrovolts == null || currentMicroamps == null ? "--W"
                : String.format(Locale.CHINA, "%.2fW",
                (double) voltageMicrovolts * currentMicroamps / 1_000_000_000_000d);
        String temperature = temperatureDeciCelsius == null ? "--°C"
                : String.format(Locale.CHINA, "%.1f°C", temperatureDeciCelsius / 10d);
        return voltage + "  " + current + "  " + power + "  " + temperature;
    }

    public String temperatureText() {
        return temperatureDeciCelsius == null ? UNAVAILABLE
                : String.format(Locale.CHINA, "%.1f °C", temperatureDeciCelsius / 10d);
    }

    public String currentLabelText() {
        return "电流";
    }

    public String powerLabelText() {
        return "功率";
    }
}
