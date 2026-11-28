package com.tunnathub.app.guard.core;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class DispatchSecurityTest {
    @Test
    public void rejectsShellMetacharactersBeforeTouchingChannel() {
        RootChannelTransport transport = new RootChannelTransport();

        CommandResult result = transport.run(
                new String[]{"/system/bin/iptables", "-A", "OUTPUT;reboot"}, 100L);

        assertFalse(result.isSuccess());
        assertTrue(result.getOutput().contains("Unsafe command argument"));
    }

    @Test
    public void rejectsEmptyCommands() {
        CommandResult result = new RootChannelTransport().run(new String[0], 100L);

        assertFalse(result.isSuccess());
        assertTrue(result.getOutput().contains("Empty command"));
    }

    @Test
    public void rejectsUnapprovedTrustedScripts() {
        CommandResult result = new RootChannelTransport().runTrustedScript(
                "reboot", 100L);

        assertFalse(result.isSuccess());
        assertTrue(result.getOutput().contains("Unsafe trusted script"));
    }
}
