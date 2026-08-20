package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/** One successfully published classified jar, used when finalizing version-level metadata. */
class PublishedClassifierJar {

    final String group
    final String artifactId
    final String version
    final String classifier
    final Path jarPath

    PublishedClassifierJar(String group, String artifactId, String version, String classifier, Path jarPath) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
        this.jarPath = jarPath
    }

    String versionKey() {
        "${group}:${artifactId}:${version}"
    }
}
