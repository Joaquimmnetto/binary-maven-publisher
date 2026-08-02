package org.example.service

import org.example.domain.ResolvedPackageBinary

import java.nio.file.Path

/**
 * End-to-end pipeline for a declarative packages config (see sample_files.yaml): reads it,
 * resolves and downloads every package/version/variant, then packages and publishes each one.
 */
class PackagesPublishingService {

    private final Path downloadDir
    private final PackagesConfigService configService
    private final PackageResolutionService resolutionService
    private final PackagingService packagingService

    PackagesPublishingService(Path stagingDir, Path downloadDir, Path localRepoOverride = null,
                               PackagesConfigService configService = new PackagesConfigService(),
                               PackageResolutionService resolutionService = new PackageResolutionService()) {
        this.downloadDir = downloadDir
        this.configService = configService
        this.resolutionService = resolutionService
        this.packagingService = new PackagingService(stagingDir, localRepoOverride)
    }

    void publishAll(Path yamlFile) {
        def config = configService.read(yamlFile)
        def resolved = resolutionService.resolve(config, downloadDir)
        resolved.each { publishOne(it) }
    }

    private void publishOne(ResolvedPackageBinary binary) {
        packagingService.packageAndPublish(binary.binaryPath, binary.group, binary.artifactId, binary.version,
                binary.classifier)
    }
}
