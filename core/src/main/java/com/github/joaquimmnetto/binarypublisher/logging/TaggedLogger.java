package com.github.joaquimmnetto.binarypublisher.logging;

import java.util.Objects;

/**
 * A {@link Logger} wrapper that prefixes every message with {@code [tag]} before forwarding to its
 * delegate {@link Logger}.
 */
public class TaggedLogger {

    private final Logger delegate;
    private final String tag;

    public TaggedLogger(Logger delegate, String tag) {
        this.delegate = Objects.requireNonNull(delegate, "delegate cannot be null");
        this.tag = Objects.requireNonNull(tag, "tag cannot be null");
    }

    public void info(String message) {
        delegate.info("[" + tag + "] " + message);
    }

    public void verbose(String message) {
        delegate.verbose("[" + tag + "] " + message);
    }

    public void error(String message) {
        delegate.error("[" + tag + "] " + message);
    }
}
