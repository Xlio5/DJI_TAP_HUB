package com.tunnathub.app.guard.core;

import java.io.IOException;

public interface PowerValueSource {
    String read(String path) throws IOException;
}
