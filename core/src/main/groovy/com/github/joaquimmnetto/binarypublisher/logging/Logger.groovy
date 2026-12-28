package com.github.joaquimmnetto.binarypublisher.logging

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription

/**
 * Instance-based logger delegating to a pluggable {@link LogBackend}. Consumers pass a configured
 * instance into pipeline stages so concurrent builds or tasks never share mutable static state.
 */
class Logger {

    private final LogBackend backend

    Logger() {
        this(new ConsoleLogBackend())
    }

    Logger(LogBackend backend) {
        this.backend = Objects.requireNonNull(backend, "backend cannot be null")
    }

    static Logger console(boolean silent = false, boolean timestamps = false, boolean verbose = false) {
        new Logger(new ConsoleLogBackend(silent, timestamps, verbose))
    }

    static Logger of(LogBackend backend) {
        new Logger(Objects.requireNonNull(backend, "backend cannot be null"))
    }

    void info(String message) {
        backend.info(message)
    }

    void verbose(String message) {
        backend.verbose(message)
    }

    void error(String message) {
        backend.error(message)
    }

    TaggedLogger withTag(String tag) {
        new TaggedLogger(this, tag)
    }

    TaggedLogger withTag(PackageDescription pack) {
        new TaggedLogger(this, pack.fullName)
    }
}
