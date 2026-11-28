package com.tunnathub.app.guard.core;

public final class CommandResult {
    private final boolean success;
    private final int exitCode;
    private final String description;
    private final String output;

    private CommandResult(boolean success, int exitCode, String description, String output) {
        this.success = success;
        this.exitCode = exitCode;
        this.description = description == null ? "" : description;
        this.output = output == null ? "" : output;
    }

    public static CommandResult success(String description, String output) {
        return new CommandResult(true, 0, description, output);
    }

    public static CommandResult failure(String description, int exitCode, String output) {
        return new CommandResult(false, exitCode, description, output);
    }

    public boolean isSuccess() {
        return success;
    }

    public int getExitCode() {
        return exitCode;
    }

    public String getDescription() {
        return description;
    }

    public String getOutput() {
        return output;
    }

    public String format() {
        return description + "\nrc=" + exitCode + "\n" + output.trim();
    }
}


