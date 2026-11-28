package com.tunnathub.app.guard.core;

public interface RootTransport {
    CommandResult ensureReady(long timeoutMs);

    CommandResult run(String[] command, long timeoutMs);

    default CommandResult runTrustedScript(String script, long timeoutMs) {
        return CommandResult.failure("Run trusted root script", 2,
                "Trusted scripts are not supported by this transport");
    }
}
