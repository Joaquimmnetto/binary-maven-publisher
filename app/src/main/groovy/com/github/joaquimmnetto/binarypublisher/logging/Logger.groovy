package com.github.joaquimmnetto.binarypublisher.logging

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription

import java.time.Instant

/**
 * Minimal application-wide logger: info-level messages go to stdout and can be suppressed
 * with --silent; error-level messages always go to stderr, silenced or not. Optionally prefixes
 * every line with the current ISO-8601 timestamp (--timestamp). Verbose-level messages
 * (--verbose) are additional, finer-grained detail below info level — still subject to --silent,
 * the same as info, since --silent's contract is "quiet all non-error output," not "quiet most of
 * it."
 */
class Logger {

    private static volatile boolean silent = false
    private static volatile boolean timestamps = false
    private static volatile boolean verboseEnabled = false

    private Logger() {}

    static void configureSilent(boolean silentMode) {
        silent = silentMode
    }

    static void configureTimestamps(boolean timestampsMode) {
        timestamps = timestampsMode
    }

    static void configureVerbose(boolean verboseMode) {
        verboseEnabled = verboseMode
    }

    static void info(String message) {
        if (!silent) {
            System.out.println(format("I", message))
        }
    }

    static void verbose(String message) {
        if (!silent && verboseEnabled) {
            System.out.println(format("V", message))
        }
    }

    static void error(String message) {
        System.err.println(format("E", message))
    }

    /** A logger that prefixes every message with {@code [tag]}, e.g. the package being processed. */
    static TaggedLogger withTag(String tag) {
        return new TaggedLogger(tag)
    }

    static TaggedLogger withTag(PackageDescription pack) {
        return new TaggedLogger(pack.fullName)
    }

    private static String format(String level, String message) {
        def levelMessage = "[$level] $message"
        return timestamps ? "${Instant.now()} ${levelMessage}" : levelMessage
    }
}
