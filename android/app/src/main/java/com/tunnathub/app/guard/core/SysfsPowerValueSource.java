package com.tunnathub.app.guard.core;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;

public final class SysfsPowerValueSource implements PowerValueSource {
    @Override
    public String read(String path) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            String value = reader.readLine();
            if (value == null) {
                throw new IOException("Empty power node: " + path);
            }
            return value.trim();
        }
    }
}
