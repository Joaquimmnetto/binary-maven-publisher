package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * Aggregator POM and Gradle module metadata for one Maven version coordinate.
 */
class VersionMetadata {

    final String group
    final String artifactId
    final String version
    final Path aggregatorPomPath
    final Path gradleModulePath

    VersionMetadata(String group, String artifactId, String version,
                    Path aggregatorPomPath, Path gradleModulePath) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.aggregatorPomPath = aggregatorPomPath
        this.gradleModulePath = gradleModulePath
    }
}
