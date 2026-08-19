package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.nio.file.Files
import java.nio.file.Path

/**
 * Fetches one work item's binary — downloading it if the variant declares a {@code url},
 * downloading a named GitHub release asset if it declares a {@code github_release}, or using a
 * local {@code path} as-is — producing a {@link ResolvedPackageBinary}. A missing local file is
 * only discoverable here, not during the pure expand stage; it's skipped and logged (returning
 * {@code null}) rather than failing the whole run.
 *
 * {@code downloadDir} doubles as a persistent cache for the {@code url}/{@code github_release}
 * cases: since a given artifactId/version/classifier/filename combination always names the same
 * content, a destination that already exists is reused as-is rather than re-downloaded — safe
 * only because {@link BinaryDownloadService}/{@link GithubReleaseService} never leave a partial
 * file at that path (they download to a sibling temp file and move it into place on success).
 * Nothing needs to be plumbed through here to make this a real cache across runs: {@code Main}
 * just needs to point {@code --cache-dir} at a location that outlives a single invocation instead
 * of the ephemeral default.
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

    ResolvedPackageBinary fetch(WorkItem item) {
        VariantBinary variant = item.variant
        TaggedLogger logger = Logger.withTag("${item.group}:${item.artifactId}")
        if (variant.local) {
            return fetchLocal(item, logger)
        }
        if (variant.githubRelease) {
            return fetchGithub(item, logger)
        }
        fetchRemote(item, logger)
    }

    private static ResolvedPackageBinary fetchLocal(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        Path binaryPath = item.variant.resolvePath(item.version)
        if (!Files.exists(binaryPath)) {
            logger.info "-> Skipping ${classifier}:${item.version} — local path ${binaryPath} does not exist"
            return null
        }
        logger.info "-> Using local binary for ${classifier}:${item.version} at ${binaryPath}"
        logger.verbose "-> ${binaryPath} is ${Files.size(binaryPath)} byte(s)"
        new ResolvedPackageBinary(binaryPath, item.group, item.artifactId, item.version, classifier, item.packaging)
    }

    private ResolvedPackageBinary fetchRemote(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        URI url = item.variant.resolveUrl(item.version)
        Path destination = downloadDir.resolve(item.artifactId).resolve(item.version).resolve(classifier).resolve(fileName(url))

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

    private ResolvedPackageBinary fetchGithub(WorkItem item, TaggedLogger logger) {
        String classifier = item.variant.classifier()
        GithubAssetRef asset = item.variant.resolveGithubAsset(item.version)
        Path destination = downloadDir.resolve(item.artifactId).resolve(item.version).resolve(classifier).resolve(asset.assetName)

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
