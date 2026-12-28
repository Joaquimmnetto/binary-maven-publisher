package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * A compiled+jarred {@link WrapperMavenProject}, ready for a consumer to publish.
 * {@code packagedBinaryPath} holds the {@code SelectPackagedFiles}-produced binary when built via
 * {@code PackagesPipeline}, allowing the additive {@code universal} variant to reuse it directly.
 */
class BuiltJar {

    final Path jarPath
    final Path pomPath
    final String group
    final String artifactId
    final String version
    final String classifier
    final Optional<Path> packagedBinaryPath

    BuiltJar(Path jarPath, Path pomPath, String group, String artifactId, String version, String classifier,
             Optional<Path> packagedBinaryPath = Optional.empty()) {
        this.jarPath = jarPath
        this.pomPath = pomPath
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
        this.packagedBinaryPath = Objects.requireNonNull(packagedBinaryPath, "packagedBinaryPath cannot be null")
    }

    static BuiltJar from(WrapperMavenProject project, Path jarPath, Optional<Path> packagedBinaryPath = Optional.empty()) {
        new BuiltJar(jarPath, project.pomPath, project.group, project.artifactId, project.version, project.classifier, packagedBinaryPath)
    }
}
