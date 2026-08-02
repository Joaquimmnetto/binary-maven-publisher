package org.example.service

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.domain.ResolvedPackageBinary
import org.example.domain.VariantBinary
import org.example.logging.Logger
import org.example.logging.TaggedLogger

import java.nio.file.Files
import java.nio.file.Path

/**
 * Walks every configured package/version/variant combination, resolving each variant's binary
 * (downloading it if the variant declares a {@code url}, or using it as-is if it declares a
 * local {@code path}) and packaging the result into a {@link ResolvedPackageBinary} — carrying
 * the variant's classifier alongside the package's plain group:artifactId — ready to be handed
 * to a {@link PackagingService}. Entries that can't be resolved yet (no explicit versions, no
 * url/path, or a path that doesn't exist on disk) are skipped and logged rather than failing the
 * whole run. Every log line for a given package is tagged with that package's group:artifactId
 * (see {@link Logger#withTag}).
 */
class PackageResolutionService {

    private final BinaryDownloadService downloadService

    PackageResolutionService(BinaryDownloadService downloadService = new BinaryDownloadService()) {
        this.downloadService = downloadService
    }

    List<ResolvedPackageBinary> resolve(PackagesConfig config, Path downloadDir) {
        config.packages.collectMany { resolvePackage(it, downloadDir) }
    }

    private List<ResolvedPackageBinary> resolvePackage(PackageDefinition pkg, Path downloadDir) {
        TaggedLogger logger = Logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (pkg.versions.isEmpty()) {
            logger.info "-> Skipping — no explicit versions configured"
            return []
        }
        pkg.versions.collectMany { version -> resolveVersion(pkg, version, downloadDir, logger) }
    }

    private List<ResolvedPackageBinary> resolveVersion(PackageDefinition pkg, String version, Path downloadDir,
                                                         TaggedLogger logger) {
        pkg.variants.findResults { variant -> resolveVariant(pkg, version, variant, downloadDir, logger) }
    }

    private ResolvedPackageBinary resolveVariant(PackageDefinition pkg, String version, VariantBinary variant,
                                                  Path downloadDir, TaggedLogger logger) {
        String classifier = variant.classifier()
        if (variant.local) {
            return resolveLocalVariant(pkg, version, classifier, variant, logger)
        }
        if (variant.downloadable) {
            return resolveDownloadableVariant(pkg, version, classifier, variant, downloadDir, logger)
        }
        logger.info "-> Skipping ${classifier} — no url or path configured"
        null
    }

    private static ResolvedPackageBinary resolveLocalVariant(PackageDefinition pkg, String version,
                                                               String classifier, VariantBinary variant,
                                                               TaggedLogger logger) {
        Path binaryPath = variant.resolvePath(version)
        if (!Files.exists(binaryPath)) {
            logger.info "-> Skipping ${classifier}:${version} — local path ${binaryPath} does not exist"
            return null
        }
        logger.info "-> Using local binary for ${classifier}:${version} at ${binaryPath}"
        new ResolvedPackageBinary(binaryPath, pkg.group, pkg.artifactId, version, classifier)
    }

    private ResolvedPackageBinary resolveDownloadableVariant(PackageDefinition pkg, String version,
                                                               String classifier, VariantBinary variant,
                                                               Path downloadDir, TaggedLogger logger) {
        URI url = variant.resolveUrl(version)
        Path destination = downloadDir.resolve(pkg.artifactId).resolve(version).resolve(classifier).resolve(fileName(url))

        logger.info "-> Downloading ${classifier}:${version} from ${url}"
        Path binaryPath = downloadService.download(url, destination)
        new ResolvedPackageBinary(binaryPath, pkg.group, pkg.artifactId, version, classifier)
    }

    private static String fileName(URI url) {
        def path = url.path
        path.substring(path.lastIndexOf('/') + 1)
    }
}
