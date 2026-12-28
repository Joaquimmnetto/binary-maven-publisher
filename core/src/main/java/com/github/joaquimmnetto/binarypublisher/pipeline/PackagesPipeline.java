package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar;
import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion;
import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition;
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig;
import com.github.joaquimmnetto.binarypublisher.domain.PipelineResult;
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication;
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary;
import com.github.joaquimmnetto.binarypublisher.domain.Result;
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata;
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem;
import com.github.joaquimmnetto.binarypublisher.domain.WrapperMavenProject;
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The core packages pipeline: resolves versions, builds classified wrapper jars in parallel
 * (including additive {@code universal} jars when enabled), and generates version-level aggregator
 * POM and optional Gradle module metadata on disk — without performing any publishing.
 */
public class PackagesPipeline {

    private final Logger logger;
    private final ResolveGithubVersions resolveGithubVersionsStage;
    private final ExpandPackageVariants packageVariantsStage;
    private final FetchVariantBinary fetchStage;
    private final NormalizeArchive normalizeStage;
    private final SelectPackagedFiles packagingStage;
    private final CreateWrapperProject projectStage;
    private final CompileAndJarProject compileStage;
    private final FilterPackageVersions versionConstraintStage;
    private final GenerateVersionMetadata metadataStage;

    public PackagesPipeline(Path stagingDir, Path downloadDir) {
        this(stagingDir, downloadDir, null, null, null, null, null, null, null, null, null, null);
    }

    public PackagesPipeline(Path stagingDir, Path downloadDir, Logger logger) {
        this(stagingDir, downloadDir, logger, null, null, null, null, null, null, null, null, null);
    }

    public PackagesPipeline(Path stagingDir, Path downloadDir, Logger logger,
                            ResolveGithubVersions resolveGithubVersionsStage,
                            ExpandPackageVariants packageVariantsStage,
                            FetchVariantBinary fetchStage) {
        this(stagingDir, downloadDir, logger, resolveGithubVersionsStage, packageVariantsStage, fetchStage,
                null, null, null, null, null, null);
    }

    public PackagesPipeline(Path stagingDir, Path downloadDir, Logger logger,
                            ResolveGithubVersions resolveGithubVersionsStage,
                            ExpandPackageVariants packageVariantsStage,
                            FetchVariantBinary fetchStage,
                            NormalizeArchive normalizeStage,
                            SelectPackagedFiles packagingStage,
                            CreateWrapperProject projectStage,
                            CompileAndJarProject compileStage,
                            FilterPackageVersions versionConstraintStage,
                            GenerateVersionMetadata metadataStage) {
        this.logger = logger != null ? logger : new Logger();
        this.resolveGithubVersionsStage = resolveGithubVersionsStage != null
                ? resolveGithubVersionsStage : new ResolveGithubVersions(null, this.logger);
        this.packageVariantsStage = packageVariantsStage != null
                ? packageVariantsStage : new ExpandPackageVariants(this.logger);
        this.fetchStage = fetchStage != null
                ? fetchStage : new FetchVariantBinary(downloadDir, true, null, null, this.logger);
        this.normalizeStage = normalizeStage != null
                ? normalizeStage : new NormalizeArchive(this.logger);
        this.packagingStage = packagingStage != null
                ? packagingStage : new SelectPackagedFiles(this.logger);
        this.projectStage = projectStage != null
                ? projectStage : new CreateWrapperProject(stagingDir, this.logger);
        this.compileStage = compileStage != null
                ? compileStage : new CompileAndJarProject(this.logger);
        this.versionConstraintStage = versionConstraintStage != null
                ? versionConstraintStage : new FilterPackageVersions(this.logger);
        Path metadataStaging = stagingDir.resolve("version-metadata");
        this.metadataStage = metadataStage != null
                ? metadataStage : new GenerateVersionMetadata(metadataStaging, null, null, this.logger);
    }

    public PipelineResult buildAll(PackagesConfig config) {
        Result<PackagesConfig, PackageConversionException> resolveResult = resolveGithubVersionsStage.resolve(config);
        var filterResult = versionConstraintStage.filter(resolveResult.value());
        var workItems = packageVariantsStage.expand(filterResult.config());
        logger.verbose("Expanded " + workItems.size() + " work item(s)");

        ConcurrentHashMap<String, List<BuiltJar>> builtByVersion = new ConcurrentHashMap<>();
        List<Optional<PackageConversionException>> variantErrors = workItems.parallelStream()
                .map(item -> buildVariantJar(item, builtByVersion))
                .toList();

        Map<String, Set<String>> expectedByVersion = new LinkedHashMap<>();
        for (WorkItem item : workItems) {
            expectedByVersion.computeIfAbsent(versionKey(item), k -> new LinkedHashSet<>())
                    .add(item.variant().classifier());
        }

        Map<String, Boolean> universalVariantByPackage = new LinkedHashMap<>();
        for (PackageDefinition pkg : filterResult.config().packages()) {
            universalVariantByPackage.put(pkg.group() + ":" + pkg.artifactId(), pkg.universalVariant());
        }

        List<BuiltPackageVersion> builtVersions = new ArrayList<>();
        List<PackageConversionException> metadataErrors = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : expectedByVersion.entrySet()) {
            String key = entry.getKey();
            Set<String> expectedClassifiers = entry.getValue();
            List<BuiltJar> built = builtByVersion.getOrDefault(key, List.of());
            if (built.isEmpty()) {
                continue;
            }
            BuiltJar first = built.get(0);
            if (Boolean.TRUE.equals(universalVariantByPackage.get(first.group() + ":" + first.artifactId()))) {
                buildUniversalVariant(first.group(), first.artifactId(), first.version(), built, key, builtByVersion);
                built = builtByVersion.get(key);
            }
            Optional<VersionMetadata> metadata = Optional.empty();
            try {
                metadata = metadataStage.generate(first.group(), first.artifactId(), first.version(), built, expectedClassifiers);
            } catch (Exception e) {
                String tag = first.group() + ":" + first.artifactId() + ":" + first.version();
                logger.withTag(tag).error("Failed to generate version metadata: "
                        + e.getClass().getSimpleName() + ": " + e.getMessage());
                metadataErrors.add(new PackageConversionException(tag, e));
            }
            builtVersions.add(new BuiltPackageVersion(first.group(), first.artifactId(), first.version(),
                    List.copyOf(built), metadata));
        }

        var allErrors = new ArrayList<PackageConversionException>(resolveResult.errors());
        allErrors.addAll(filterResult.errors());
        for (Optional<PackageConversionException> error : variantErrors) {
            error.ifPresent(allErrors::add);
        }
        allErrors.addAll(metadataErrors);
        return new PipelineResult(builtVersions, allErrors);
    }

    private Optional<PackageConversionException> buildVariantJar(WorkItem item,
                                                                 ConcurrentHashMap<String, List<BuiltJar>> builtJars) {
        PackageDescription pack = item.packageDescription();
        TaggedLogger log = logger.withTag(pack);
        try {
            log.verbose("Starting fetch (" + pack.version() + ")");
            Optional<ResolvedPackageBinary> resolvedBinary = fetchStage.fetch(item);
            if (resolvedBinary.isEmpty()) {
                log.info("Could not resolve sources for this variant");
                return Optional.empty();
            }
            log.verbose("Starting normalize");
            ResolvedPackageBinary normalizedBinary = normalizeStage.normalizeToZip(pack, resolvedBinary.get());
            log.verbose("Starting select packaged files");
            ResolvedPackageBinary packagedBinary = packagingStage.select(pack, normalizedBinary);
            log.verbose("Starting create maven project stage");
            WrapperMavenProject wrapperProject = projectStage.createMavenProject(pack, packagedBinary);
            log.verbose("Starting compile JAR");
            BuiltJar jar = compileStage.compile(wrapperProject);
            BuiltJar builtJar = new BuiltJar(jar.jarPath(), jar.pomPath(), jar.group(), jar.artifactId(),
                    jar.version(), jar.classifier(), Optional.of(packagedBinary.binaryPath()));

            builtJars.compute(versionKey(item), (k, existing) -> {
                List<BuiltJar> updated = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
                updated.add(builtJar);
                return updated;
            });
        } catch (Exception e) {
            log.error("Failed to process " + item.version() + ": " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return Optional.of(new PackageConversionException(pack.fullName(), e));
        }
        return Optional.empty();
    }

    private void buildUniversalVariant(String group, String artifactId, String version,
                                       List<BuiltJar> built, String versionKey,
                                       ConcurrentHashMap<String, List<BuiltJar>> builtJars) {
        TaggedLogger log = logger.withTag(group + ":" + artifactId + ":" + version);
        try {
            Map<String, ResolvedPackageBinary> resourcesByClassifier = new LinkedHashMap<>();
            for (BuiltJar jar : built) {
                if (!PackageDescription.UNIVERSAL_CLASSIFIER.equals(jar.classifier())
                        && isPlainPlatformClassifier(jar.classifier())) {
                    Path packagedPath = jar.packagedBinaryPath()
                            .orElseThrow(() -> new IllegalStateException(
                                    "Missing packagedBinaryPath for " + group + ":" + artifactId + ":" + version + ":" + jar.classifier()));
                    resourcesByClassifier.put(jar.classifier(), new ResolvedPackageBinary(packagedPath));
                }
            }

            if (resourcesByClassifier.isEmpty()) {
                log.info("Skipping universal variant: no plain <os>-<arch> classifier was built");
                return;
            }

            PackageDescription pack = new PackageDescription(group, artifactId, version, PackageDescription.UNIVERSAL_CLASSIFIER);
            log.verbose("Starting create universal maven project stage ("
                    + resourcesByClassifier.keySet().stream().sorted().toList() + ")");
            WrapperMavenProject wrapperProject = projectStage.createUniversalMavenProject(pack, resourcesByClassifier);
            log.verbose("Starting compile universal JAR");
            BuiltJar jar = compileStage.compile(wrapperProject);

            builtJars.compute(versionKey, (k, existing) -> {
                List<BuiltJar> updated = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
                updated.add(jar);
                return updated;
            });
        } catch (Exception e) {
            log.error("Failed to build universal variant: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static boolean isPlainPlatformClassifier(String classifier) {
        try {
            return PlatformPublication.parse(classifier).releaseSuffix() == null;
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static String versionKey(WorkItem item) {
        return item.group() + ":" + item.artifactId() + ":" + item.version();
    }
}
