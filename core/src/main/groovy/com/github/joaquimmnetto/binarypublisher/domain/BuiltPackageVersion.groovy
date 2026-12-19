package com.github.joaquimmnetto.binarypublisher.domain

/**
 * All built classified wrapper jars for a single {@code group:artifactId:version}, alongside its
 * generated {@link VersionMetadata} (empty if metadata generation failed unexpectedly, preserving
 * the valid built jars).
 */
class BuiltPackageVersion {

    final String group
    final String artifactId
    final String version
    final List<BuiltJar> jars
    final Optional<VersionMetadata> metadata

    BuiltPackageVersion(String group, String artifactId, String version,
                        List<BuiltJar> jars, Optional<VersionMetadata> metadata = Optional.empty()) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.jars = Objects.requireNonNull(jars, "jars cannot be null")
        this.metadata = Objects.requireNonNull(metadata, "metadata cannot be null")
    }
}
