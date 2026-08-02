package org.example.pipeline

import org.example.domain.ResolvedPackageBinary
import org.example.domain.VariantBinary
import org.example.domain.WorkItem
import org.example.logging.Logger
import org.example.logging.TaggedLogger

import java.nio.file.Files
import java.nio.file.Path

/**
 * Fetches one work item's binary — downloading it if the variant declares a {@code url}, or
 * using a local {@code path} as-is — producing a {@link ResolvedPackageBinary}. A missing local
 * file is only discoverable here, not during the pure expand stage; it's skipped and logged
 * (returning {@code null}) rather than failing the whole run.
 */
class FetchVariantBinary {

    private final Path downloadDir
    private final BinaryDownloadService downloadService

    FetchVariantBinary(Path downloadDir, BinaryDownloadService downloadService = new BinaryDownloadService()) {
        this.downloadDir = downloadDir
        this.downloadService = downloadService
    }

    ResolvedPackageBinary fetch(WorkItem item) {
        VariantBinary variant = item.variant
        TaggedLogger logger = Logger.withTag("${item.group}:${item.artifactId}")
        variant.local ? fetchLocal(item, logger) : fetchRemote(item, logger)
    }

    private static ResolvedPackageBinary fetchLocal(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        Path binaryPath = item.variant.resolvePath(item.version)
        if (!Files.exists(binaryPath)) {
            logger.info "-> Skipping ${classifier}:${item.version} — local path ${binaryPath} does not exist"
            return null
        }
        logger.info "-> Using local binary for ${classifier}:${item.version} at ${binaryPath}"
        new ResolvedPackageBinary(binaryPath, item.group, item.artifactId, item.version, classifier)
    }

    private ResolvedPackageBinary fetchRemote(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        URI url = item.variant.resolveUrl(item.version)
        Path destination = downloadDir.resolve(item.artifactId).resolve(item.version).resolve(classifier).resolve(fileName(url))

        logger.info "-> Downloading ${classifier}:${item.version} from ${url}"
        Path binaryPath = downloadService.download(url, destination)
        new ResolvedPackageBinary(binaryPath, item.group, item.artifactId, item.version, classifier)
    }

    private static String fileName(URI url) {
        def path = url.path
        path.substring(path.lastIndexOf('/') + 1)
    }
}
