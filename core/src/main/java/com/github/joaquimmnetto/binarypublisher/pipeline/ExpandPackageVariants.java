package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition;
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig;
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec;
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary;
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource;
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Expands a {@link PackagesConfig} into a flat list of work items — one per package/version/
 * variant that declares a usable binary source.
 */
public class ExpandPackageVariants {

    private final Logger logger;

    public ExpandPackageVariants() {
        this(null);
    }

    public ExpandPackageVariants(Logger logger) {
        this.logger = logger != null ? logger : new Logger();
    }

    public List<WorkItem> expand(PackagesConfig config) {
        List<WorkItem> items = new ArrayList<>();
        for (PackageDefinition pkg : config.packages()) {
            items.addAll(expandPackage(pkg, config.githubToken()));
        }
        return items;
    }

    private List<WorkItem> expandPackage(PackageDefinition pkg, String githubToken) {
        TaggedLogger log = logger.withTag(pkg.group() + ":" + pkg.artifactId());
        if (pkg.versions().isEmpty()) {
            log.info("Skipping — no explicit versions configured");
            return List.of();
        }
        List<WorkItem> items = new ArrayList<>();
        for (String version : pkg.versions()) {
            items.addAll(expandVersion(pkg, version, githubToken, log));
        }
        return items;
    }

    private List<WorkItem> expandVersion(PackageDefinition pkg, String version, String githubToken,
                                         TaggedLogger logger) {
        List<WorkItem> items = new ArrayList<>();
        for (VariantBinary variant : pkg.variants()) {
            WorkItem item = expandVariant(pkg, version, variant, githubToken, logger);
            if (item != null) {
                items.add(item);
            }
        }
        return items;
    }

    private static WorkItem expandVariant(PackageDefinition pkg, String version, VariantBinary variant,
                                          String githubToken, TaggedLogger logger) {
        if (!variant.isLocal() && !variant.hasRemoteSource()) {
            logger.info("Skipping " + variant.classifier() + " — no url, path, or github_release configured");
            return null;
        }
        logger.verbose("Including " + variant.classifier() + ":" + version + " (sources: " + sourceKind(variant) + ")");
        PackagingSpec packaging = variant.packaging() != null ? variant.packaging() : pkg.packaging();
        return new WorkItem(pkg.group(), pkg.artifactId(), version, variant, pkg.githubRepo(), githubToken, packaging);
    }

    private static String sourceKind(VariantBinary variant) {
        if (variant.isLocal()) {
            return "local";
        }
        Map<VariantRemoteSource.Kind, Long> counts = new LinkedHashMap<>();
        for (VariantRemoteSource source : variant.remoteSources()) {
            counts.merge(source.kind(), 1L, Long::sum);
        }
        List<String> parts = new ArrayList<>(counts.size());
        for (Map.Entry<VariantRemoteSource.Kind, Long> entry : counts.entrySet()) {
            parts.add(entry.getValue() + "x" + entry.getKey().name());
        }
        return String.join(", ", parts);
    }
}
