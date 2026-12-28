package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PipelineResult
import com.github.joaquimmnetto.binarypublisher.domain.Result
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.pipeline.PackagesPipeline

import java.nio.file.Path

/**
 * Orchestrates the CLI flow: builds artifacts via {@link PackagesPipeline#buildAll} and then
 * sequentially installs each version's jars and metadata via {@link PublishArtifact}. Version
 * metadata is skipped when any jar for that version fails to publish so the local repository never
 * exposes metadata pointing at missing jars.
 */
class CliPublishRunner {

    private final Logger logger
    private final PackagesPipeline pipeline
    private final PublishArtifact publishStage

    CliPublishRunner(Path stagingDir, Path downloadDir, Path localRepoOverride = null,
                     Logger logger = null, PackagesPipeline pipeline = null, PublishArtifact publishStage = null) {
        this.logger = logger ?: new Logger()
        this.pipeline = pipeline ?: new PackagesPipeline(stagingDir, downloadDir, this.logger)
        this.publishStage = publishStage ?: new PublishArtifact(localRepoOverride, this.logger)
    }

    Result<List<BuiltPackageVersion>, PackageConversionException> publishAll(PackagesConfig config) {
        PipelineResult result = pipeline.buildAll(config)
        List<BuiltPackageVersion> publishedVersions = []
        List<PackageConversionException> publishErrors = []

        for (BuiltPackageVersion version : result.versions) {
            boolean allJarsPublished = true
            boolean metadataPublished = true
            for (BuiltJar jar : version.jars) {
                try {
                    publishStage.publishVariantJarLocal(jar)
                } catch (Exception e) {
                    allJarsPublished = false
                    def tag = "${jar.group}:${jar.artifactId}:${jar.version}:${jar.classifier}"
                    logger.withTag(tag).error("Failed to publish variant jar: ${e.class.simpleName}: ${e.message}")
                    publishErrors.add(new PackageConversionException(tag, e))
                }
            }
            if (allJarsPublished && version.metadata.present) {
                try {
                    publishStage.publishVersionMetadataLocal(version.metadata.get())
                } catch (Exception e) {
                    metadataPublished = false
                    def tag = "${version.group}:${version.artifactId}:${version.version}"
                    logger.withTag(tag).error("Failed to publish version metadata: ${e.class.simpleName}: ${e.message}")
                    publishErrors.add(new PackageConversionException(tag, e))
                }
            } else if (!allJarsPublished && version.metadata.present) {
                metadataPublished = false
                logger.withTag("${version.group}:${version.artifactId}:${version.version}")
                        .error("Skipping version metadata publish because one or more variant jars failed to publish")
            }
            if (allJarsPublished && metadataPublished) {
                publishedVersions.add(version)
            }
        }

        return Result.of(publishedVersions, result.errors + publishErrors)
    }
}
