package com.tunnathub.app.guard.core;

import android.os.SystemClock;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RootChannelTransport implements RootTransport {
    private static final String CONFIG = "/data/local/tmp/wlm_evil.json";
    private static final String DISPATCH = "/data/local/tmp/dispatch.sh";
    private static final File COMMAND_FILE = new File("/data/local/tmp/rcmd");
    private static final File OUTPUT_FILE = new File("/data/local/tmp/rout");
    private static final Pattern EXIT_MARKER = Pattern.compile("(?s)(.*)\\n?\\[rc=(\\d+)]\\s*$");
    private static final Pattern SAFE_ARGUMENT = Pattern.compile("[-A-Za-z0-9_./:%]+\\z");
    private static final Pattern SAFE_SYSFS_SCRIPT = Pattern.compile(
            "\\Q/mnt/dji_persist/.sup/toybox\\E printf %s "
                    + "(?:soc:dji_devices|353|out|0|1) \\| "
                    + "\\Q/mnt/dji_persist/.sup/toybox\\E dd of="
                    + "(?:/sys/bus/platform/drivers/dji-devices/(?:unbind|bind)"
                    + "|/sys/class/gpio/(?:export|unexport|gpio353/(?:direction|value)))\\z");

    private static final Object CHANNEL_LOCK = new Object();
    private static boolean channelDesynchronized;

    @Override
    public CommandResult ensureReady(long timeoutMs) {
        CommandResult probe = probeRoot(1_500L);
        if (probe.isSuccess()) {
            return probe;
        }

        if (!new File(CONFIG).canRead() || !new File(DISPATCH).canRead()) {
            return CommandResult.failure("Prepare root channel", 2,
                    "Missing readable injection files under /data/local/tmp");
        }

        CommandResult property = runLocal(new String[]{
                "/system/bin/setprop", "wlm_product.cfg.json", CONFIG
        }, null, 2_000L);
        if (!property.isSuccess()) {
            return property;
        }
        CommandResult restart = runLocal(new String[]{
                "/system/bin/setprop", "ctl.restart", "dji_wlm"
        }, null, 2_000L);
        if (!restart.isSuccess()) {
            return restart;
        }

        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        CommandResult last = probe;
        while (SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(250L);
            last = probeRoot(1_500L);
            if (last.isSuccess()) {
                return last;
            }
        }
        return CommandResult.failure("Prepare root channel", 124, last.getOutput());
    }

    @Override
    public CommandResult run(String[] command, long timeoutMs) {
        if (command == null || command.length == 0) {
            return CommandResult.failure("Run root command", 2, "Empty command");
        }
        StringBuilder commandText = new StringBuilder();
        for (String argument : command) {
            if (argument == null || !SAFE_ARGUMENT.matcher(argument).matches()) {
                return CommandResult.failure("Run root command", 2,
                        "Unsafe command argument");
            }
            if (commandText.length() > 0) {
                commandText.append(' ');
            }
            commandText.append(argument);
        }

        return runCommandText(commandText.toString(), timeoutMs);
    }

    @Override
    public CommandResult runTrustedScript(String script, long timeoutMs) {
        if (script == null || !SAFE_SYSFS_SCRIPT.matcher(script).matches()) {
            return CommandResult.failure("Run trusted root script", 2,
                    "Unsafe trusted script");
        }
        return runCommandText(script, timeoutMs);
    }

    private CommandResult runCommandText(String commandText, long timeoutMs) {
        synchronized (CHANNEL_LOCK) {
            if (!COMMAND_FILE.canWrite() || !OUTPUT_FILE.canWrite()) {
                return CommandResult.failure(commandText, 13,
                        "Root channel files are not writable");
            }
            if (channelDesynchronized) {
                CommandResult drained = drainLateResult(timeoutMs);
                if (!drained.isSuccess()) {
                    return drained;
                }
                channelDesynchronized = false;
            }
            try {
                writeFile(OUTPUT_FILE, "");
                writeFile(COMMAND_FILE, commandText + "\n");
            } catch (IOException e) {
                return CommandResult.failure(commandText, 5, e.toString());
            }

            long deadline = SystemClock.elapsedRealtime() + timeoutMs;
            while (SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(50L);
                String output;
                try {
                    output = readFile(OUTPUT_FILE);
                } catch (IOException e) {
                    return CommandResult.failure(commandText, 5, e.toString());
                }
                Matcher marker = EXIT_MARKER.matcher(output);
                if (marker.matches()) {
                    int exitCode = Integer.parseInt(marker.group(2));
                    String body = marker.group(1).trim();
                    return exitCode == 0
                            ? CommandResult.success(commandText, body)
                            : CommandResult.failure(commandText, exitCode, body);
                }
            }
            channelDesynchronized = true;
            return CommandResult.failure(commandText, 124,
                    "Root command timeout; channel quarantined until the late result is drained");
        }
    }

    private CommandResult drainLateResult(long timeoutMs) {
        long deadline = SystemClock.elapsedRealtime() + timeoutMs;
        while (SystemClock.elapsedRealtime() < deadline) {
            SystemClock.sleep(50L);
            try {
                Matcher marker = EXIT_MARKER.matcher(readFile(OUTPUT_FILE));
                if (marker.matches()) {
                    writeFile(OUTPUT_FILE, "");
                    return CommandResult.success("Drain late root result", marker.group(0));
                }
            } catch (IOException e) {
                return CommandResult.failure("Drain late root result", 5, e.toString());
            }
        }
        return CommandResult.failure("Drain late root result", 124,
                "Root channel remains desynchronized; no new command was submitted");
    }

    private CommandResult probeRoot(long timeoutMs) {
        CommandResult id = run(new String[]{"/system/bin/id"}, timeoutMs);
        if (!id.isSuccess() || !id.getOutput().contains("uid=0")) {
            return CommandResult.failure("Probe root channel", 1, id.getOutput());
        }
        CommandResult status = run(new String[]{"/system/bin/cat", "/proc/self/status"}, timeoutMs);
        if (!status.isSuccess() || status.getOutput().contains("CapEff:\t0000000000000000")) {
            return CommandResult.failure("Probe root capabilities", 1, status.getOutput());
        }
        return CommandResult.success("Root channel ready", id.getOutput());
    }

    private static CommandResult runLocal(String[] command, String stdin, long timeoutMs) {
        String description = String.join(" ", command);
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (stdin != null) {
                process.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
            }
            process.getOutputStream().close();
            boolean completed = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!completed) {
                process.destroy();
                return CommandResult.failure(description, 124, "Local command timeout");
            }
            String output = readStream(process.getInputStream());
            return process.exitValue() == 0
                    ? CommandResult.success(description, output)
                    : CommandResult.failure(description, process.exitValue(), output);
        } catch (Exception e) {
            return CommandResult.failure(description, 5, e.toString());
        }
    }

    private static void writeFile(File file, String value) throws IOException {
        try (FileOutputStream output = new FileOutputStream(file, false)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
            output.flush();
        }
    }

    private static String readFile(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file)) {
            return readStream(input);
        }
    }

    private static String readStream(java.io.InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) >= 0) {
            output.write(buffer, 0, count);
        }
        return output.toString("UTF-8");
    }
}
