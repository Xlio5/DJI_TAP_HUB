package com.tunnathub.app.guard.core;

public final class RadioState {
    private final boolean gpioExported;
    private final String direction;
    private final String value;
    private final boolean driverBound;

    public RadioState(boolean gpioExported, String direction, String value, boolean driverBound) {
        this.gpioExported = gpioExported;
        this.direction = direction == null ? "" : direction.trim();
        this.value = value == null ? "" : value.trim();
        this.driverBound = driverBound;
    }

    public boolean isDisabled() {
        return gpioExported && "out".equals(direction) && "0".equals(value) && !driverBound;
    }

    public boolean isEnabled() {
        return driverBound && !gpioExported;
    }

    public boolean isGpioExported() {
        return gpioExported;
    }

    public String describe() {
        return "gpioExported=" + gpioExported
                + ", direction=" + direction
                + ", value=" + value
                + ", driverBound=" + driverBound;
    }
}


