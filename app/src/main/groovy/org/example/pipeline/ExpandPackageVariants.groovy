package org.example.pipeline

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.domain.VariantBinary
import org.example.domain.WorkItem
import org.example.logging.Logger
import org.example.logging.TaggedLogger

/**
 * Expands a {@link PackagesConfig} into a flat list of work items — one per package/version/
 * variant that declares a usable binary source (a {@code url} or a {@code path}). Pure: no I/O
 * happens here, only the config's own declared shape is consulted. A package with no explicit
 * versions, or a variant with neither a url nor a path, is skipped and logged rather than failing
 * the whole run. Every log line is tagged with the package's group:artifactId (see
 * {@link Logger#withTag}).
 */
class ExpandPackageVariants {

    List<WorkItem> expand(PackagesConfig config) {
        config.packages.collectMany { expandPackage(it) }
    }

    private List<WorkItem> expandPackage(PackageDefinition pkg) {
        TaggedLogger logger = Logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (pkg.versions.isEmpty()) {
            logger.info "-> Skipping — no explicit versions configured"
            return []
        }
        pkg.versions.collectMany { version -> expandVersion(pkg, version, logger) }
    }

    private List<WorkItem> expandVersion(PackageDefinition pkg, String version, TaggedLogger logger) {
        pkg.variants.findResults { variant -> expandVariant(pkg, version, variant, logger) }
    }

    private static WorkItem expandVariant(PackageDefinition pkg, String version, VariantBinary variant,
                                           TaggedLogger logger) {
        if (!variant.downloadable && !variant.local) {
            logger.info "-> Skipping ${variant.classifier()} — no url or path configured"
            return null
        }
        new WorkItem(pkg.group, pkg.artifactId, version, variant)
    }
}
