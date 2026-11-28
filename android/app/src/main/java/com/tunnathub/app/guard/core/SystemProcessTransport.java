package com.tunnathub.app.guard.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

public final class SystemProcessTransport implements ProcessTransport {
    @Override
    public CommandResult run(List<String> argv, String stdin, long timeoutMs) {
        String description = String.join(" ", argv);
        try {
            Process process = new ProcessBuilder(argv).redirectErrorStream(true).start();
            if (stdin != null) {
                process.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
            }
            process.getOutputStream().close();
            boolean completed = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!completed) {
                process.destroy();
                return CommandResult.failure(description, 124, "Command timeout");
            }
            String output = readAll(process);
            return process.exitValue() == 0
                    ? CommandResult.success(description, output)
                    : CommandResult.failure(description, process.exitValue(), output);
        } catch (Exception e) {
            return CommandResult.failure(description, 5, e.toString());
        }
    }

    private static String readAll(Process process) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        int count;
        while ((count = process.getInputStream().read(buffer)) >= 0) {
            output.write(buffer, 0, count);
        }
        return output.toString("UTF-8");
    }
}


