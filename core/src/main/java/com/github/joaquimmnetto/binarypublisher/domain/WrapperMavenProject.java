package com.github.joaquimmnetto.binarypublisher.domain;

import java.nio.file.Path;

/**
 * A Maven-layout project scaffolded on disk for one resolved variant, ready to compile.
 */
public record WrapperMavenProject(
        Path projectDir,
        Path pomPath,
        String group,
        String artifactId,
        String version,
        String classifier,
        String stagingName
) {

    public String getFullIdentifier() {
        return group + ":" + artifactId + ":" + version + ":" + classifier;
    }

    public Path getMvnTargetDir() {
        return projectDir.resolve("target");
    }

    public Path getCompiledClassesDir() {
        return getMvnTargetDir().resolve("classes");
    }

    public Path getJavaSourceRoot() {
        return projectDir.resolve("src").resolve("main").resolve("java");
    }

    public Path getResourcesRoot() {
        return projectDir.resolve("src").resolve("main").resolve("resources");
    }
}
