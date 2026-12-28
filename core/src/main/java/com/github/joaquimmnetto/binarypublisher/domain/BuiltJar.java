package com.github.joaquimmnetto.binarypublisher.domain;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * A compiled+jarred {@link WrapperMavenProject}, ready for a consumer to publish.
 */
public record BuiltJar(
        Path jarPath,
        Path pomPath,
        String group,
        String artifactId,
        String version,
        String classifier,
        Optional<Path> packagedBinaryPath
) {

    public BuiltJar {
        Objects.requireNonNull(packagedBinaryPath, "packagedBinaryPath cannot be null");
    }

    public BuiltJar(Path jarPath, Path pomPath, String group, String artifactId, String version, String classifier) {
        this(jarPath, pomPath, group, artifactId, version, classifier, Optional.empty());
    }

    public static BuiltJar from(WrapperMavenProject project, Path jarPath) {
        return from(project, jarPath, Optional.empty());
    }

    public static BuiltJar from(WrapperMavenProject project, Path jarPath, Optional<Path> packagedBinaryPath) {
        return new BuiltJar(jarPath, project.pomPath(), project.group(), project.artifactId(),
                project.version(), project.classifier(), packagedBinaryPath);
    }
}
