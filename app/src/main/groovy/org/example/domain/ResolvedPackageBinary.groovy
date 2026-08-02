package org.example.domain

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

    ResolvedPackageBinary(Path binaryPath, String group, String artifactId, String version, String classifier) {
        this.binaryPath = binaryPath
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
    }

    /** A filesystem-unique name for this exact variant — distinct from the plain Maven artifactId. */
    String stagingName() {
        "${artifactId}-${classifier}"
    }

    /** An otherwise-identical copy pointing at a different file — e.g. after normalization. */
    ResolvedPackageBinary withBinaryPath(Path newBinaryPath) {
        new ResolvedPackageBinary(newBinaryPath, group, artifactId, version, classifier)
    }
}
