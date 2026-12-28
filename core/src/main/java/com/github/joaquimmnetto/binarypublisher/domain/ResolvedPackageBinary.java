package com.github.joaquimmnetto.binarypublisher.domain;

import java.nio.file.Path;

/**
 * A single resolved variant binary — fetched (or found locally) and, once normalized, guaranteed
 * archive-free.
 */
public record ResolvedPackageBinary(Path binaryPath, PackagingSpec packaging) {

    public ResolvedPackageBinary(Path binaryPath) {
        this(binaryPath, null);
    }

    public ResolvedPackageBinary withBinaryPath(Path newBinaryPath) {
        return new ResolvedPackageBinary(newBinaryPath, packaging);
    }
}
