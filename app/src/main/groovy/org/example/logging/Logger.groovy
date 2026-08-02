package org.example.logging

import java.time.Instant

/**
 * Minimal application-wide logger: info-level messages go to stdout and can be suppressed
 * with --silent; error-level messages always go to stderr, silenced or not. Optionally prefixes
 * every line with the current ISO-8601 timestamp (--timestamp).
 */
class Logger {

    private static volatile boolean silent = false
    private static volatile boolean timestamps = false

    private Logger() {}

    static void configureSilent(boolean silentMode) {
        silent = silentMode
    }

    static void configureTimestamps(boolean timestampsMode) {
        timestamps = timestampsMode
    }

    static void info(String message) {
        if (!silent) {
            System.out.println(format(message))
        }
    }

    static void error(String message) {
        System.err.println(format(message))
    }

    /** A logger that prefixes every message with {@code [tag]}, e.g. the package being processed. */
    static TaggedLogger withTag(String tag) {
        new TaggedLogger(tag)
    }

    private static String format(String message) {
        timestamps ? "${Instant.now()} ${message}" : message
    }
}
