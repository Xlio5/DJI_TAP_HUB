package com.tunnathub.app.guard.core;

public final class PowerTelemetryReader {
    private static final String BASE = "/sys/class/power_supply/aprimary-bat/";

    private final PowerValueSource source;

    public PowerTelemetryReader(PowerValueSource source) {
        this.source = source;
    }

    public PowerTelemetry read() {
        return new PowerTelemetry(
                readInteger("capacity"),
                readText("status"),
                readLong("voltage_now"),
                readLong("current_now"),
                readInteger("temp"));
    }

    private String readText(String name) {
        try {
            String value = source.read(BASE + name);
            return value == null ? null : value.trim();
        } catch (Exception ignored) {
            return null;
        }
    }

    private Integer readInteger(String name) {
        String value = readText(name);
        if (value == null) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private Long readLong(String name) {
        String value = readText(name);
        if (value == null) {
            return null;
        }
        try {
            return Long.valueOf(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
