package com.github.joaquimmnetto.binarypublisher.domain

import java.nio.file.Path

/** One successfully published classified jar, used when finalizing version-level metadata. */
class PublishedClassifierJar {

    final String group
    final String artifactId
    final String version
    final String classifier
    final Path artifact
    final Path jar

    PublishedClassifierJar(String group, String artifactId, String version, String classifier,
                           Path variantArtifact,
                           Path variantJar) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
        this.artifact = variantArtifact
        this.jar = variantJar
    }
}
