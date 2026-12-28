package com.github.joaquimmnetto.binarypublisher.gradle;

import com.github.joaquimmnetto.binarypublisher.logging.LogBackend;
import org.gradle.api.logging.Logger;

import java.util.Objects;

/**
 * Adapts {@link LogBackend} calls from {@code :core} to a Gradle task/project {@link Logger}.
 */
public class GradleLogBackend implements LogBackend {

    private final Logger delegate;

    public GradleLogBackend(Logger delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate cannot be null");
    }

    @Override
    public void info(String message) {
        delegate.lifecycle(message);
    }

    @Override
    public void verbose(String message) {
        delegate.info(message);
    }

    @Override
    public void error(String message) {
        delegate.error(message);
    }
}
