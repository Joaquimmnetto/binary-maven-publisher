package org.example.domain

import java.nio.file.Path

/**
 * A single resolved variant binary, holding exactly what a {@code PackagingService} needs to
 * wrap and publish it under its real Maven coordinates — including its classifier.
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
}
