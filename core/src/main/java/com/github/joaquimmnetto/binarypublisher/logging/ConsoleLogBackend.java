package com.github.joaquimmnetto.binarypublisher.logging;

import java.time.Instant;

/**
 * Default {@link LogBackend} writing {@code [I]}/{@code [V]} lines to stdout and {@code [E]}
 * lines to stderr, with optional ISO-8601 UTC timestamps.
 */
public class ConsoleLogBackend implements LogBackend {

    private final boolean silent;
    private final boolean timestamps;
    private final boolean verboseEnabled;

    public ConsoleLogBackend() {
        this(false, false, false);
    }

    public ConsoleLogBackend(boolean silent, boolean timestamps, boolean verboseEnabled) {
        this.silent = silent;
        this.timestamps = timestamps;
        this.verboseEnabled = verboseEnabled;
    }

    public boolean isSilent() {
        return silent;
    }

    public boolean isTimestamps() {
        return timestamps;
    }

    public boolean isVerboseEnabled() {
        return verboseEnabled;
    }

    @Override
    public void info(String message) {
        if (!silent) {
            System.out.println(format("I", message));
        }
    }

    @Override
    public void verbose(String message) {
        if (!silent && verboseEnabled) {
            System.out.println(format("V", message));
        }
    }

    @Override
    public void error(String message) {
        System.err.println(format("E", message));
    }

    private String format(String level, String message) {
        String levelMessage = "[" + level + "] " + message;
        return timestamps ? Instant.now() + " " + levelMessage : levelMessage;
    }
}
