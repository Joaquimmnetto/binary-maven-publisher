package com.github.joaquimmnetto.binarypublisher.logging;

/**
 * Output sink for {@link Logger}, allowing consumers (such as the CLI or a future Gradle plugin)
 * to route log lines to their own logging system.
 */
public interface LogBackend {
    void info(String message);
    void verbose(String message);
    void error(String message);
}
