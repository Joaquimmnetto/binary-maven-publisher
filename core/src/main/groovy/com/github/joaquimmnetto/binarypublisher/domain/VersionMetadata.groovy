package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * Aggregator POM and optional Gradle module metadata for one Maven version coordinate.
 * {@code gradleModulePath} is empty when a version has no auto-selectable platform classifiers
 * (for example, a {@code musl}-only release).
 */
class VersionMetadata {

    final String group
    final String artifactId
    final String version
    final Path aggregatorPomPath
    final Optional<Path> gradleModulePath

    VersionMetadata(String group, String artifactId, String version,
                    Path aggregatorPomPath, Optional<Path> gradleModulePath = Optional.empty()) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.aggregatorPomPath = Objects.requireNonNull(aggregatorPomPath, "aggregatorPomPath cannot be null")
        this.gradleModulePath = Objects.requireNonNull(gradleModulePath, "gradleModulePath cannot be null")
    }
}
