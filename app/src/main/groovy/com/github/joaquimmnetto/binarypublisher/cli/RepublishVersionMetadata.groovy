package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.pipeline.FinalizeVersionPublication
import com.github.joaquimmnetto.binarypublisher.pipeline.PublishArtifact

import java.nio.file.Files
import java.nio.file.Path

/**
 * Rebuilds aggregator POM and Gradle {@code .module} for a version already published as classified
 * jars (metadata-only refresh — no re-download or re-compile).
 */
class RepublishVersionMetadata {

    static void main(String[] args) {
        if (args.length < 5) {
            Logger.error 'Usage: RepublishVersionMetadata <local-maven-repo> <groupId> <artifactId> <version> <classifier> [more classifiers...]'
            System.exit(1)
        }
        Path localRepo = Path.of(args[0])
        String group = args[1]
        String artifactId = args[2]
        String version = args[3]
        List<String> classifiers = args[4..<args.length].toList()

        def groupPath = group.replace('.', '/')
        Path versionDir = localRepo.resolve(groupPath).resolve(artifactId).resolve(version)
        if (!Files.isDirectory(versionDir)) {
            Logger.error "Version directory not found: ${versionDir}"
            System.exit(1)
        }

        def published = classifiers.collect { classifier ->
            Path jar = versionDir.resolve("${artifactId}-${version}-${classifier}.jar")
            if (!Files.exists(jar)) {
                throw new IllegalStateException("Missing jar: ${jar}")
            }
            new PublishedClassifierJar(group, artifactId, version, classifier, jar, jar)
        }

        Path staging = versionDir.resolve('.metadata-staging')
        new FinalizeVersionPublication(staging, new PublishArtifact(localRepo))
                .finalizeVersion(group, artifactId, version, published, classifiers as Set)
        Logger.info "Republished metadata for ${group}:${artifactId}:${version}"
    }
}
