package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.nio.file.Files
import java.nio.file.Path

/**
 * Fetches one work item's binary — using a local {@code path} as-is, or trying each declared
 * remote source ({@code url} / {@code github_release}) in order until one succeeds — producing a
 * {@link ResolvedPackageBinary}. A missing local file is only discoverable here, not during the
 * pure expand stage; it's skipped and logged (returning {@code null}) rather than failing the
 * whole run. When every remote source fails, this stage also returns {@code null} after logging
 * each attempt.
 *
 * {@code downloadDir} doubles as a persistent cache for remote downloads: since a given
 * artifactId/version/classifier/filename combination always names the same content, a destination
 * that already exists is reused as-is rather than re-downloaded — safe only because
 * {@link BinaryDownloadService}/{@link GithubReleaseService} never leave a partial file at that
 * path (they download to a sibling temp file and move it into place on success).
 */
class FetchVariantBinary {

    private final Path downloadDir
    private final BinaryDownloadService downloadService
    private final GithubReleaseService githubReleaseService

    FetchVariantBinary(Path downloadDir, BinaryDownloadService downloadService = new BinaryDownloadService(),
                        GithubReleaseService githubReleaseService = new GithubReleaseService()) {
        this.downloadDir = downloadDir
        this.downloadService = downloadService
        this.githubReleaseService = githubReleaseService
    }

    Optional<ResolvedPackageBinary> fetch(WorkItem item) {
        VariantBinary variant = item.variant
        TaggedLogger logger = Logger.withTag(item.fullName)
        if (variant.local) {
            return fetchLocal(item, logger)
        }
        return fetchRemoteSources(item, logger)
    }

    private static Optional<ResolvedPackageBinary> fetchLocal(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        Path binaryPath = item.variant.resolvePath(item.version)
        if (!Files.exists(binaryPath)) {
            logger.info "-> Skipping ${classifier}:${item.version} — local path ${binaryPath} does not exist"
            return Optional.empty()
        }
        logger.info "-> Using local binary for ${classifier}:${item.version} at ${binaryPath}"
        logger.verbose "-> ${binaryPath} is ${Files.size(binaryPath)} byte(s)"
        return Optional.of(
            new ResolvedPackageBinary(binaryPath, item.group, item.artifactId, item.version, classifier, item.packaging)
        )
    }

    private Optional<ResolvedPackageBinary> fetchRemoteSources(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        List<VariantRemoteSource> sources = item.variant.remoteSources
        if (sources.isEmpty()) {
            logger.info "-> Skipping ${classifier}:${item.version} — no url, path, or github_release configured"
            return Optional.empty()
        }
        def failures = []
        for(VariantRemoteSource source : sources) {
            try {
                def resolved = fetchSingleRemoteSource(item, source, logger)
                logger.info "-> Resolved using source ${source.kind}: ${source.template}"
                return Optional.of(resolved)
            } catch (Exception e) {
                failures.add("${source.describe()}: ${e.message}")
                logger.verbose "-> Source ${source.describe()} has failed: ${e.class.simpleName}: ${e.message}"
            }
        }
        logger.error "-> All ${sources.size()} remote source(s) failed for ${classifier}:${item.version}: ${failures.join('; ')}"
        return Optional.empty()
    }

    private ResolvedPackageBinary fetchSingleRemoteSource(WorkItem item, VariantRemoteSource source,
                                                          TaggedLogger logger) {
        if (source.kind == VariantRemoteSource.Kind.URL) {
            return fetchRemoteUrl(item, source.template, logger)
        }
        return fetchRemoteGithub(item, source.template, logger)
    }

    private ResolvedPackageBinary fetchRemoteUrl(WorkItem item, String urlTemplate, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        URI url = item.variant.resolveUrl(item.version, urlTemplate)
        Path destination = downloadDir.resolve(item.artifactId).resolve(item.version).resolve(classifier)
                .resolve(fileName(url))

        if (Files.exists(destination)) {
            logger.info "-> Using cached download for ${classifier}:${item.version} at ${destination}"
            return new ResolvedPackageBinary(destination, item.group, item.artifactId, item.version, classifier, item.packaging)
        }

        logger.info "-> Downloading ${classifier}:${item.version} from ${url}"
        logger.verbose "-> Destination: ${destination}"
        Path binaryPath = downloadService.download(url, destination)
        logger.verbose "-> Downloaded ${Files.size(binaryPath)} byte(s) to ${binaryPath}"
        new ResolvedPackageBinary(binaryPath, item.group, item.artifactId, item.version, classifier, item.packaging)
    }

    private ResolvedPackageBinary fetchRemoteGithub(WorkItem item, String githubReleaseTemplate, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        GithubAssetRef asset = item.variant.resolveGithubAsset(item.version, githubReleaseTemplate)
        Path destination = downloadDir.resolve(item.artifactId).resolve(item.version).resolve(classifier)
                .resolve(asset.assetName)

        if (Files.exists(destination)) {
            logger.info "-> Using cached download for ${classifier}:${item.version} at ${destination}"
            return new ResolvedPackageBinary(destination, item.group, item.artifactId, item.version, classifier, item.packaging)
        }

        logger.info "-> Downloading ${classifier}:${item.version} from GitHub release ${item.githubRepo}@${asset.tag}"
        logger.verbose "-> Asset: ${asset.assetName}, destination: ${destination}"
        Path binaryPath = githubReleaseService.downloadAsset(item.githubRepo, asset, destination, item.githubToken)
        logger.verbose "-> Downloaded ${Files.size(binaryPath)} byte(s) to ${binaryPath}"
        new ResolvedPackageBinary(binaryPath, item.group, item.artifactId, item.version, classifier, item.packaging)
    }

    private static String fileName(URI url) {
        def path = url.path
        path.substring(path.lastIndexOf('/') + 1)
    }
}
