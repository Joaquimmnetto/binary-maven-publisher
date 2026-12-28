package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.pipeline.GenerateVersionMetadata

import java.nio.file.Files
import java.nio.file.Path

/**
 * Rebuilds aggregator POM and optional Gradle {@code .module} for a version already published as
 * classified jars (metadata-only refresh — no re-download or re-compile).
 */
class RepublishVersionMetadata {

    static void main(String[] args) {
        int code = run(args)
        if (code != 0) {
            System.exit(code)
        }
    }

    static int run(String[] args, Logger logger = null) {
        def log = logger ?: new Logger()
        if (args.length < 5) {
            log.error 'Usage: RepublishVersionMetadata <local-maven-repo> <groupId> <artifactId> <version> <classifier> [more classifiers...]'
            return 1
        }
        Path localRepo = Path.of(args[0])
        String group = args[1]
        String artifactId = args[2]
        String version = args[3]
        List<String> classifiers = args[4..<args.length].toList()

        def groupPath = group.replace('.', '/')
        Path versionDir = localRepo.resolve(groupPath).resolve(artifactId).resolve(version)
        if (!Files.isDirectory(versionDir)) {
            log.error "Version directory not found: ${versionDir}"
            return 1
        }

        List<BuiltJar> builtJars = []
        for (String classifier : classifiers) {
            Path jar = versionDir.resolve("${artifactId}-${version}-${classifier}.jar")
            if (!Files.exists(jar)) {
                log.error "Missing jar: ${jar}"
                return 1
            }
            builtJars.add(new BuiltJar(jar, null, group, artifactId, version, classifier))
        }

        Path staging = versionDir.resolve('.metadata-staging')
        Optional<VersionMetadata> metadata = new GenerateVersionMetadata(staging, null, null, log)
                .generate(group, artifactId, version, builtJars, classifiers as Set)
        if (!metadata.present) {
            log.error "No version metadata generated for ${group}:${artifactId}:${version}"
            return 1
        }
        new PublishArtifact(localRepo, log).publishVersionMetadataLocal(metadata.get())
        log.info "Republished metadata for ${group}:${artifactId}:${version}"
        return 0
    }
}
