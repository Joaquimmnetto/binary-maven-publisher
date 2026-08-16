package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * A compiled+jarred {@link WrapperMavenProject}, ready to publish.
 */
class BuiltJar {

    final Path jarPath
    final Path pomPath
    final String group
    final String artifactId
    final String version
    final String classifier

    BuiltJar(Path jarPath, Path pomPath, String group, String artifactId, String version, String classifier) {
        this.jarPath = jarPath
        this.pomPath = pomPath
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
    }

    static BuiltJar from(WrapperMavenProject project, Path jarPath) {
        new BuiltJar(jarPath, project.pomPath, project.group, project.artifactId, project.version, project.classifier)
    }
}
