package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * A single resolved variant binary — fetched (or found locally) and, once normalized, guaranteed
 * archive-free — holding exactly what the pipeline needs to scaffold and publish it under its
 * real Maven coordinates, including its classifier.
 */
class ResolvedPackageBinary {

    final Path binaryPath
    final String group
    final String artifactId
    final String version
    final String classifier
    final PackagingSpec packaging

    ResolvedPackageBinary(Path binaryPath, String group, String artifactId, String version, String classifier,
                          PackagingSpec packaging = null) {
        this.binaryPath = binaryPath
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
        this.packaging = packaging
    }

    /**
     * A filesystem-unique name for this exact variant — distinct from the plain Maven artifactId.
     * Includes the version, not just artifactId/classifier: two versions of the same
     * artifactId/classifier (e.g. nodejs 24.18.1 and 26.5.1, both linux-x64) are still two
     * distinct work items processed concurrently by {@code PackagesPipeline}, and each needs its
     * own staging directory/compile output — sharing one would mean two threads scaffolding,
     * compiling, and deleting each other's stale-jar cleanup in the same directory at once.
     */
    String stagingName() {
        "${artifactId}-${classifier}-${version}"
    }

    /** An otherwise-identical copy pointing at a different file — e.g. after normalization. */
    ResolvedPackageBinary cloneWithBinaryPath(Path newBinaryPath) {
        new ResolvedPackageBinary(newBinaryPath, group, artifactId, version, classifier, packaging)
    }
}
