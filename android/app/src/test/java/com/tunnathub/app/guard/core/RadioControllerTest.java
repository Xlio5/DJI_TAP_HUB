package com.tunnathub.app.guard.core;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class RadioControllerTest {
    @Test
    public void alreadyExportedIsSuccessWhenFinalStateIsOff() {
        FakeRootTransport transport = new FakeRootTransport("0");
        CommandResult result = new RadioController(transport).setDisabled(true);
        assertTrue(result.format(), result.isSuccess());
        assertTrue(transport.joinedCommands().contains("gpio353/value"));
    }

    @Test
    public void commandSuccessDoesNotHideWrongFinalValue() {
        FakeRootTransport transport = new FakeRootTransport("1");
        CommandResult result = new RadioController(transport).setDisabled(true);
        assertFalse(result.isSuccess());
    }

    @Test
    public void unavailableRootDoesNotExecuteAnyRadioCommand() {
        FakeRootTransport transport = new FakeRootTransport("0");
        transport.ready = false;

        CommandResult result = new RadioController(transport).setDisabled(true);

        assertFalse(result.isSuccess());
        assertTrue(transport.commands.isEmpty());
    }

    private static final class FakeRootTransport implements RootTransport {
        private final String finalValue;
        private final List<String> commands = new ArrayList<>();
        private boolean ready = true;

        private FakeRootTransport(String finalValue) {
            this.finalValue = finalValue;
        }

        @Override
        public CommandResult ensureReady(long timeoutMs) {
            return ready ? CommandResult.success("ready", "uid=0")
                    : CommandResult.failure("ready", 1, "not root");
        }

        @Override
        public CommandResult run(String[] argv, long timeoutMs) {
            String command = String.join(" ", argv);
            commands.add(command);
            if (command.contains("drivers/dji-devices/unbind")) {
                return CommandResult.failure(command, 1, "No such device");
            }
            if (command.contains("/sys/class/gpio/export")) {
                return CommandResult.failure(command, 1, "Device or resource busy");
            }
            if (command.contains("test -e /sys/class/gpio/gpio353")) {
                return CommandResult.success(command, "");
            }
            if (command.contains("test -e /sys/bus/platform/drivers/dji-devices/soc:dji_devices")) {
                return CommandResult.failure(command, 1, "absent");
            }
            if (command.endsWith("cat /sys/class/gpio/gpio353/direction")) {
                return CommandResult.success(command, "out\n");
            }
            if (command.endsWith("cat /sys/class/gpio/gpio353/value")) {
                return CommandResult.success(command, finalValue + "\n");
            }
            return CommandResult.success(command, "ok");
        }

        @Override
        public CommandResult runTrustedScript(String script, long timeoutMs) {
            commands.add(script);
            return CommandResult.success("script", "ok");
        }

        private String joinedCommands() {
            return String.join("\n", commands);
        }
    }
}
