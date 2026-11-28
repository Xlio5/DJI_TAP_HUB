package com.tunnathub.app.guard.core;

import java.util.List;

public interface ProcessTransport {
    CommandResult run(List<String> argv, String stdin, long timeoutMs);
}


