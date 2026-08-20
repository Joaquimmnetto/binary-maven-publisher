package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.nio.file.Files
import java.nio.file.Path

/**
 * Builds aggregator POM and Gradle {@code .module} for one version from successfully published jars.
 */
class FinalizeVersionPublication {

    private final GenerateAggregatorPom aggregatorPomStage
    private final GenerateGradleModuleMetadata moduleMetadataStage
    private final PublishArtifact publishStage
    private final Path metadataStagingDir

    FinalizeVersionPublication(Path metadataStagingDir,
                               PublishArtifact publishStage = null,
                               GenerateAggregatorPom aggregatorPomStage = new GenerateAggregatorPom(),
                               GenerateGradleModuleMetadata moduleMetadataStage = new GenerateGradleModuleMetadata()) {
        this.metadataStagingDir = metadataStagingDir
        this.publishStage = publishStage ?: new PublishArtifact()
        this.aggregatorPomStage = aggregatorPomStage
        this.moduleMetadataStage = moduleMetadataStage
    }

    void finalizeVersion(String group, String artifactId, String version,
                         List<PublishedClassifierJar> publishedJars,
                         Set<String> expectedClassifiers) {
        if (publishedJars.isEmpty()) {
            return
        }
        TaggedLogger logger = Logger.withTag("${group}:${artifactId}:${version}")
        def publishedClassifiers = publishedJars.collect { it.classifier } as Set
        if (publishedClassifiers != expectedClassifiers) {
            def missing = expectedClassifiers - publishedClassifiers
            logger.info "Finalizing with ${publishedClassifiers.size()} variant(s); missing: ${missing.sort().join(', ')}"
        }

        def classifiers = publishedClassifiers.sort()
        Path staging = metadataStagingDir.resolve("${artifactId}-${version}-metadata")
        Path pomPath = aggregatorPomStage.generate(group, artifactId, version, classifiers, staging)
        Path modulePath = moduleMetadataStage.generate(publishedJars, staging)

        def metadata = new VersionMetadata(group, artifactId, version, pomPath, modulePath)
        publishStage.publishVersionMetadataLocal(metadata)
        logger.verbose "Installed version metadata for ${group}:${artifactId}:${version}"
    }
}
