package com.github.joaquimmnetto.binarypublisher.logging

import java.time.Instant

/**
 * Default {@link LogBackend} writing {@code [I]}/{@code [V]} lines to stdout and {@code [E]}
 * lines to stderr, with optional ISO-8601 UTC timestamps.
 */
class ConsoleLogBackend implements LogBackend {

    final boolean silent
    final boolean timestamps
    final boolean verboseEnabled

    ConsoleLogBackend(boolean silent = false, boolean timestamps = false, boolean verboseEnabled = false) {
        this.silent = silent
        this.timestamps = timestamps
        this.verboseEnabled = verboseEnabled
    }

    @Override
    void info(String message) {
        if (!silent) {
            System.out.println(format("I", message))
        }
    }

    @Override
    void verbose(String message) {
        if (!silent && verboseEnabled) {
            System.out.println(format("V", message))
        }
    }

    @Override
    void error(String message) {
        System.err.println(format("E", message))
    }

    private String format(String level, String message) {
        def levelMessage = "[$level] $message"
        return timestamps ? "${Instant.now()} ${levelMessage}" : levelMessage
    }
}
