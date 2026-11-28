package com.tunnathub.app.guard.core;

public final class RadioController implements RadioControl {
    private static final String TOYBOX = "/mnt/dji_persist/.sup/toybox";
    private static final String DRIVER = "/sys/bus/platform/drivers/dji-devices";
    private static final String DEVICE = DRIVER + "/soc:dji_devices";
    private static final String GPIO = "/sys/class/gpio/gpio353";
    private static final long TIMEOUT_MS = 4_000L;

    private static final long ROOT_READY_TIMEOUT_MS = 10_000L;
    private final RootTransport transport;

    public RadioController(RootTransport transport) {
        this.transport = transport;
    }

    public CommandResult setDisabled(boolean disabled) {
        CommandResult ready = transport.ensureReady(ROOT_READY_TIMEOUT_MS);
        if (!ready.isSuccess()) {
            return ready;
        }
        if (disabled) {
            dd(DRIVER + "/unbind", "soc:dji_devices");
            dd("/sys/class/gpio/export", "353");
            dd(GPIO + "/direction", "out");
            dd(GPIO + "/value", "0");
        } else {
            RadioState before = readState();
            if (before.isGpioExported()) {
                dd(GPIO + "/value", "1");
                dd("/sys/class/gpio/unexport", "353");
            }
            dd(DRIVER + "/bind", "soc:dji_devices");
        }

        RadioState state = readStateUnchecked();
        boolean success = disabled ? state.isDisabled() : state.isEnabled();
        String description = disabled ? "Disable radio" : "Enable radio";
        return success
                ? CommandResult.success(description, state.describe())
                : CommandResult.failure(description, 1, state.describe());
    }

    public RadioState readState() {
        return readStateUnchecked();
    }

    public CommandResult readStateResult() {
        CommandResult ready = transport.ensureReady(ROOT_READY_TIMEOUT_MS);
        if (!ready.isSuccess()) return ready;
        RadioState state = readStateUnchecked();
        return CommandResult.success("Observe radio state", state.describe());
    }

    private RadioState readStateUnchecked() {
        boolean exported = exists(GPIO);
        String direction = "";
        String value = "";
        if (exported) {
            direction = cat(GPIO + "/direction").getOutput();
            value = cat(GPIO + "/value").getOutput();
        }
        boolean bound = exists(DEVICE);
        return new RadioState(exported, direction, value, bound);
    }

    private CommandResult dd(String path, String value) {
        return transport.runTrustedScript(
                TOYBOX + " printf %s " + value + " | " + TOYBOX + " dd of=" + path,
                TIMEOUT_MS);
    }

    private CommandResult cat(String path) {
        return transport.run(new String[]{TOYBOX, "cat", path}, TIMEOUT_MS);
    }

    private boolean exists(String path) {
        return transport.run(new String[]{TOYBOX, "test", "-e", path}, TIMEOUT_MS).isSuccess();
    }
}
