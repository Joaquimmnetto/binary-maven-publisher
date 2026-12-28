package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar;
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication;
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Generates version-level aggregator POM and optional Gradle {@code .module} metadata on disk
 * from built classified wrapper jars, without performing any repository publishing.
 */
public class GenerateVersionMetadata {

    private final GenerateAggregatorPom aggregatorPomStage;
    private final GenerateGradleModuleMetadata moduleMetadataStage;
    private final Path metadataStagingDir;
    private final Logger logger;

    public GenerateVersionMetadata(Path metadataStagingDir) {
        this(metadataStagingDir, null, null, null);
    }

    public GenerateVersionMetadata(Path metadataStagingDir,
                                   GenerateAggregatorPom aggregatorPomStage,
                                   GenerateGradleModuleMetadata moduleMetadataStage,
                                   Logger logger) {
        this.metadataStagingDir = metadataStagingDir;
        this.aggregatorPomStage = aggregatorPomStage != null ? aggregatorPomStage : new GenerateAggregatorPom();
        this.moduleMetadataStage = moduleMetadataStage != null ? moduleMetadataStage : new GenerateGradleModuleMetadata();
        this.logger = logger != null ? logger : new Logger();
    }

    public Optional<VersionMetadata> generate(String group, String artifactId, String version,
                                              List<BuiltJar> builtJars, Set<String> expectedClassifiers) throws IOException {
        if (builtJars.isEmpty()) {
            return Optional.empty();
        }
        TaggedLogger log = logger.withTag(group + ":" + artifactId + ":" + version);
        Set<String> builtClassifiers = new LinkedHashSet<>();
        for (BuiltJar jar : builtJars) {
            builtClassifiers.add(jar.classifier());
        }
        Set<String> missing = new TreeSet<>();
        if (expectedClassifiers != null) {
            for (String expected : expectedClassifiers) {
                if (!builtClassifiers.contains(expected)) {
                    missing.add(expected);
                }
            }
        }
        if (!missing.isEmpty()) {
            log.info("Finalizing with " + builtClassifiers.size() + " variant(s); missing: " + String.join(", ", missing));
        }

        List<String> classifiers = builtClassifiers.stream().sorted().toList();
        Path staging = metadataStagingDir.resolve(group + "-" + artifactId + "-" + version + "-metadata");
        Path pomPath = aggregatorPomStage.generate(group, artifactId, version, classifiers, staging);

        boolean hasAutoSelectable = builtJars.stream()
                .anyMatch(jar -> !PackageDescription.UNIVERSAL_CLASSIFIER.equals(jar.classifier())
                        && isAutoSelectable(jar.classifier()));
        Optional<Path> modulePath;
        if (hasAutoSelectable) {
            modulePath = Optional.of(moduleMetadataStage.generate(builtJars, staging));
        } else {
            log.info("Skipping Gradle module metadata: no auto-selectable platform classifiers for "
                    + group + ":" + artifactId + ":" + version);
            modulePath = Optional.empty();
        }

        log.verbose("Generated version metadata for " + group + ":" + artifactId + ":" + version + " at " + staging);
        return Optional.of(new VersionMetadata(group, artifactId, version, pomPath, modulePath));
    }

    private static boolean isAutoSelectable(String classifier) {
        try {
            return PlatformPublication.parse(classifier).autoSelectableOnHost();
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }
}
