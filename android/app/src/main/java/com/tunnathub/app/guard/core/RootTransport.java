package com.tunnathub.app.guard.core;

public interface RootTransport {
    CommandResult ensureReady(long timeoutMs);

    CommandResult run(String[] command, long timeoutMs);
}


