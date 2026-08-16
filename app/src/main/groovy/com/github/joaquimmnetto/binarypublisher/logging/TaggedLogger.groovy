package com.github.joaquimmnetto.binarypublisher.logging

/**
 * A {@link Logger} variant that prefixes every message with a {@code [tag]}, printed after the
 * timestamp (if enabled) and before the message. Silent/timestamp behavior is inherited from the
 * static {@link Logger} configuration — create one per unit of work via {@link Logger#withTag}.
 */
class TaggedLogger {

    private final String tag

    TaggedLogger(String tag) {
        this.tag = tag
    }

    void info(String message) {
        Logger.info("[${tag}] ${message}")
    }

    void verbose(String message) {
        Logger.verbose("[${tag}] ${message}")
    }

    void error(String message) {
        Logger.error("[${tag}] ${message}")
    }
}
