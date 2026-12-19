package com.github.joaquimmnetto.binarypublisher.logging;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;

import java.util.Objects;

/**
 * Instance-based logger delegating to a pluggable {@link LogBackend}. Consumers pass a configured
 * instance into pipeline stages so concurrent builds or tasks never share mutable static state.
 */
public class Logger {

    private final LogBackend backend;

    public Logger() {
        this(new ConsoleLogBackend());
    }

    public Logger(LogBackend backend) {
        this.backend = Objects.requireNonNull(backend, "backend cannot be null");
    }

    public static Logger console() {
        return console(false, false, false);
    }

    public static Logger console(boolean silent, boolean timestamps, boolean verbose) {
        return new Logger(new ConsoleLogBackend(silent, timestamps, verbose));
    }

    public static Logger of(LogBackend backend) {
        return new Logger(Objects.requireNonNull(backend, "backend cannot be null"));
    }

    public void info(String message) {
        backend.info(message);
    }

    public void verbose(String message) {
        backend.verbose(message);
    }

    public void error(String message) {
        backend.error(message);
    }

    public TaggedLogger withTag(String tag) {
        return new TaggedLogger(this, tag);
    }

    public TaggedLogger withTag(PackageDescription pack) {
        return new TaggedLogger(this, pack.fullName());
    }
}
