package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * A single resolved variant binary — fetched (or found locally) and, once normalized, guaranteed
 * archive-free — holding exactly what the pipeline needs to scaffold and publish it under its
 * real Maven coordinates, including its classifier.
 */
class ResolvedPackageBinary {

    final Path binaryPath
    final PackagingSpec packaging

    ResolvedPackageBinary(Path binaryPath, PackagingSpec packaging = null) {
        this.binaryPath = binaryPath
        this.packaging = packaging
    }

    /** An otherwise-identical copy pointing at a different file — e.g. after normalization. */
    ResolvedPackageBinary withBinaryPath(Path newBinaryPath) {
        new ResolvedPackageBinary(newBinaryPath, packaging)
    }
}
