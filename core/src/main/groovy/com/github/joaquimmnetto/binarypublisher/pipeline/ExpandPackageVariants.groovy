package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.util.stream.Collectors

/**
 * Expands a {@link PackagesConfig} into a flat list of work items — one per package/version/
 * variant that declares a usable binary source (a {@code url}, a {@code path}, or a
 * {@code github_release}). Pure: no I/O happens here.
 */
class ExpandPackageVariants {

    private final Logger logger

    ExpandPackageVariants(Logger logger = null) {
        this.logger = logger ?: new Logger()
    }

    List<WorkItem> expand(PackagesConfig config) {
        config.packages.collectMany { expandPackage(it, config.githubToken) }
    }

    private List<WorkItem> expandPackage(PackageDefinition pkg, String githubToken) {
        TaggedLogger log = logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (pkg.versions.isEmpty()) {
            log.info "Skipping — no explicit versions configured"
            return []
        }
        pkg.versions.collectMany { version -> expandVersion(pkg, version, githubToken, log) }
    }

    private List<WorkItem> expandVersion(PackageDefinition pkg, String version, String githubToken,
                                         TaggedLogger logger) {
        pkg.variants.findResults { variant -> expandVariant(pkg, version, variant, githubToken, logger) }
    }

    private static WorkItem expandVariant(PackageDefinition pkg, String version, VariantBinary variant,
                                          String githubToken, TaggedLogger logger) {
        if (!variant.local && !variant.hasRemoteSource()) {
            logger.info "Skipping ${variant.classifier()} — no url, path, or github_release configured"
            return null
        }
        logger.verbose "Including ${variant.classifier()}:${version} (sources: ${sourceKind(variant)})"
        PackagingSpec packaging = variant.packaging ?: pkg.packaging
        new WorkItem(pkg.group, pkg.artifactId, version, variant, pkg.githubRepo, githubToken, packaging)
    }

    private static String sourceKind(VariantBinary variant) {
        if (variant.local) {
            return "local"
        }
        def sourceKindCount = variant.remoteSources.stream().collect(
                Collectors.groupingBy { VariantRemoteSource it -> it.kind }
        ).entrySet()
                .collect { new Tuple2<>(it.key, it.value.size()) }
        sourceKindCount.collect { "${it.v2}x${it.v1.name()}" }.join(", ")
    }
}
