package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.nio.file.Path

/**
 * Generates version-level aggregator POM and optional Gradle {@code .module} metadata on disk
 * from built classified wrapper jars, without performing any repository publishing.
 */
class GenerateVersionMetadata {

    private final GenerateAggregatorPom aggregatorPomStage
    private final GenerateGradleModuleMetadata moduleMetadataStage
    private final Path metadataStagingDir
    private final Logger logger

    GenerateVersionMetadata(Path metadataStagingDir,
                            GenerateAggregatorPom aggregatorPomStage = null,
                            GenerateGradleModuleMetadata moduleMetadataStage = null,
                            Logger logger = null) {
        this.metadataStagingDir = metadataStagingDir
        this.aggregatorPomStage = aggregatorPomStage ?: new GenerateAggregatorPom()
        this.moduleMetadataStage = moduleMetadataStage ?: new GenerateGradleModuleMetadata()
        this.logger = logger ?: new Logger()
    }

    Optional<VersionMetadata> generate(String group, String artifactId, String version,
                                       List<BuiltJar> builtJars, Set<String> expectedClassifiers) {
        if (builtJars.isEmpty()) {
            return Optional.empty()
        }
        TaggedLogger log = logger.withTag("${group}:${artifactId}:${version}")
        def builtClassifiers = builtJars.collect { it.classifier } as Set
        def missing = (expectedClassifiers ?: [] as Set) - builtClassifiers
        if (!missing.isEmpty()) {
            log.info "Finalizing with ${builtClassifiers.size()} variant(s); missing: ${missing.sort().join(', ')}"
        }

        def classifiers = builtClassifiers.toSorted()
        Path staging = metadataStagingDir.resolve("${group}-${artifactId}-${version}-metadata")
        Path pomPath = aggregatorPomStage.generate(group, artifactId, version, classifiers, staging)

        boolean hasAutoSelectable = builtJars.any { jar ->
            jar.classifier != PackageDescription.UNIVERSAL_CLASSIFIER && isAutoSelectable(jar.classifier)
        }
        Optional<Path> modulePath
        if (hasAutoSelectable) {
            modulePath = Optional.of(moduleMetadataStage.generate(builtJars, staging))
        } else {
            log.info "Skipping Gradle module metadata: no auto-selectable platform classifiers for ${group}:${artifactId}:${version}"
            modulePath = Optional.empty()
        }

        log.verbose "Generated version metadata for ${group}:${artifactId}:${version} at ${staging}"
        return Optional.of(new VersionMetadata(group, artifactId, version, pomPath, modulePath))
    }

    private static boolean isAutoSelectable(String classifier) {
        try {
            return PlatformPublication.parse(classifier).autoSelectableOnHost()
        } catch (IllegalArgumentException ignored) {
            return false
        }
    }
}
