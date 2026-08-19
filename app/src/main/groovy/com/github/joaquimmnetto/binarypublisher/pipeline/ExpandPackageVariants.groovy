package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.util.stream.Collector
import java.util.stream.Collectors

/**
 * Expands a {@link PackagesConfig} into a flat list of work items — one per package/version/
 * variant that declares a usable binary source (a {@code url}, a {@code path}, or a
 * {@code github_release}). Pure: no I/O happens here, only the config's own declared shape is
 * consulted — by the time this runs, {@code ResolveGithubVersions} has already turned any
 * `versions: { from_github: true }` package into one with an explicit versions list, so this
 * stage never has to talk to GitHub itself. A package with no explicit versions, or a variant
 * with neither a url, path, nor github_release, is skipped and logged rather than failing the
 * whole run. Every log line is tagged with the package's group:artifactId (see
 * {@link Logger#withTag}).
 */
class ExpandPackageVariants {

    List<WorkItem> expand(PackagesConfig config) {
        config.packages.collectMany { expandPackage(it, config.githubToken) }
    }

    private List<WorkItem> expandPackage(PackageDefinition pkg, String githubToken) {
        TaggedLogger logger = Logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (pkg.versions.isEmpty()) {
            logger.info "-> Skipping — no explicit versions configured"
            return []
        }
        pkg.versions.collectMany { version -> expandVersion(pkg, version, githubToken, logger) }
    }

    private List<WorkItem> expandVersion(PackageDefinition pkg, String version, String githubToken,
                                          TaggedLogger logger) {
        pkg.variants.findResults { variant -> expandVariant(pkg, version, variant, githubToken, logger) }
    }

    private static WorkItem expandVariant(PackageDefinition pkg, String version, VariantBinary variant,
                                           String githubToken, TaggedLogger logger) {
        if (!variant.local && !variant.hasRemoteSource()) {
            logger.info "-> Skipping ${variant.classifier()} — no url, path, or github_release configured"
            return null
        }
        logger.verbose "-> Including ${variant.classifier()}:${version} (sources: ${sourceKind(variant)})"
        // A variant's own packaging: block, if declared, replaces the package root's entirely —
        // never merged field-by-field (see PackagingSpec).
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
        .collect {new Tuple2<>(it.key, it.value.size()) }
        def sourcesDescription = sourceKindCount.collect { "${it.v2}x${it.v1.name()}"}.join(", ")
        return sourcesDescription
    }
}
