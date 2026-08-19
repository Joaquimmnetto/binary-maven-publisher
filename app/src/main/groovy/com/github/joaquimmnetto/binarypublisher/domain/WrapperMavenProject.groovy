package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/**
 * A Maven-layout project scaffolded on disk for one resolved variant, ready to compile.
 * {@code stagingName} is the filesystem-unique identity the project was scaffolded under —
 * distinct from the real Maven {@code artifactId} it will eventually be published as.
 */
class WrapperMavenProject {

    final Path projectDir
    final Path pomPath
    final String group
    final String artifactId
    final String version
    final String classifier
    final String stagingName

    WrapperMavenProject(Path projectDir, Path pomPath, String group, String artifactId, String version,
                        String classifier, String stagingName) {
        this.projectDir = projectDir
        this.pomPath = pomPath
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
        this.stagingName = stagingName
    }

    String getFullIdentifier() {
        return "${group}:${artifactId}:${version}:${classifier}"
    }

    Path getMvnTargetDir() {
        return projectDir.resolve("target")
    }

    Path getCompiledClassesDir() {
        return mvnTargetDir.resolve("classes")
    }

    Path getJavaSourceRoot() {
        return projectDir.resolve("src").resolve("main").resolve("java")
    }

    Path getResourcesRoot() {
        return projectDir.resolve("src").resolve("main").resolve("resources")
    }

}
