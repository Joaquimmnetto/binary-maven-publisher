package com.github.joaquimmnetto.binarypublisher.domain;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * Aggregator POM and optional Gradle module metadata for one Maven version coordinate.
 */
public record VersionMetadata(
        String group,
        String artifactId,
        String version,
        Path aggregatorPomPath,
        Optional<Path> gradleModulePath
) {

    public VersionMetadata {
        Objects.requireNonNull(aggregatorPomPath, "aggregatorPomPath cannot be null");
        Objects.requireNonNull(gradleModulePath, "gradleModulePath cannot be null");
    }

    public VersionMetadata(String group, String artifactId, String version, Path aggregatorPomPath) {
        this(group, artifactId, version, aggregatorPomPath, Optional.empty());
    }
}
