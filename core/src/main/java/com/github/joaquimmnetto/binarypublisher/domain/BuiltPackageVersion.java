package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * All built classified wrapper jars for a single {@code group:artifactId:version}, alongside its
 * generated {@link VersionMetadata}.
 */
public record BuiltPackageVersion(
        String group,
        String artifactId,
        String version,
        List<BuiltJar> jars,
        Optional<VersionMetadata> metadata
) {

    public BuiltPackageVersion {
        Objects.requireNonNull(jars, "jars cannot be null");
        jars = List.copyOf(jars);
        Objects.requireNonNull(metadata, "metadata cannot be null");
    }

    public BuiltPackageVersion(String group, String artifactId, String version, List<BuiltJar> jars) {
        this(group, artifactId, version, jars, Optional.empty());
    }
}
