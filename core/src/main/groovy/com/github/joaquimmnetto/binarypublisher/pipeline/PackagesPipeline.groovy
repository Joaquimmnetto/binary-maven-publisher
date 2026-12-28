package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PipelineResult
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException
import com.github.joaquimmnetto.binarypublisher.logging.Logger

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The core packages pipeline: resolves versions, builds classified wrapper jars in parallel
 * (including additive {@code universal} jars when enabled), and generates version-level aggregator
 * POM and optional Gradle module metadata on disk — without performing any publishing.
 */
class PackagesPipeline {

    private final Logger logger
    private final ResolveGithubVersions resolveGithubVersionsStage
    private final ExpandPackageVariants packageVariantsStage
    private final FetchVariantBinary fetchStage
    private final NormalizeArchive normalizeStage
    private final SelectPackagedFiles packagingStage
    private final CreateWrapperProject projectStage
    private final CompileAndJarProject compileStage
    private final FilterPackageVersions versionConstraintStage
    private final GenerateVersionMetadata metadataStage

    PackagesPipeline(Path stagingDir, Path downloadDir, Logger logger = null,
                     ResolveGithubVersions resolveGithubVersionsStage = null,
                     ExpandPackageVariants packageVariantsStage = null,
                     FetchVariantBinary fetchStage = null,
                     NormalizeArchive normalizeStage = null,
                     SelectPackagedFiles packagingStage = null,
                     CreateWrapperProject projectStage = null,
                     CompileAndJarProject compileStage = null,
                     FilterPackageVersions versionConstraintStage = null,
                     GenerateVersionMetadata metadataStage = null) {
        this.logger = logger ?: new Logger()
        this.resolveGithubVersionsStage = resolveGithubVersionsStage ?: new ResolveGithubVersions(null, this.logger)
        this.packageVariantsStage = packageVariantsStage ?: new ExpandPackageVariants(this.logger)
        this.fetchStage = fetchStage ?: new FetchVariantBinary(downloadDir, true, null, null, this.logger)
        this.normalizeStage = normalizeStage ?: new NormalizeArchive(this.logger)
        this.packagingStage = packagingStage ?: new SelectPackagedFiles(this.logger)
        this.projectStage = projectStage ?: new CreateWrapperProject(stagingDir, this.logger)
        this.compileStage = compileStage ?: new CompileAndJarProject(this.logger)
        this.versionConstraintStage = versionConstraintStage ?: new FilterPackageVersions(this.logger)
        Path metadataStaging = stagingDir.resolve('version-metadata')
        this.metadataStage = metadataStage ?: new GenerateVersionMetadata(metadataStaging, null, null, this.logger)
    }

    PipelineResult buildAll(PackagesConfig config) {
        def resolvedConfig = resolveGithubVersionsStage.resolve(config)
        def filterResult = versionConstraintStage.filter(resolvedConfig)
        def workItems = packageVariantsStage.expand(filterResult.config)
        logger.verbose "Expanded ${workItems.size()} work item(s)"

        def builtByVersion = new ConcurrentHashMap<String, List<BuiltJar>>()
        def variantErrors = workItems.stream()
                .parallel()
                .map { buildVariantJar(it, builtByVersion) }
                .toList()
        def expectedByVersion = workItems.groupBy { versionKey(it) }
                .collectEntries { key, items -> [(key): items.collect { it.variant.classifier() } as Set] }
        def universalVariantByPackage = filterResult.config.packages
                .collectEntries { ["${it.group}:${it.artifactId}".toString(), it.universalVariant] }

        List<BuiltPackageVersion> builtVersions = []
        List<PackageConversionException> metadataErrors = []
        expectedByVersion.each { String versionKey, Set<String> expectedClassifiers ->
            def built = builtByVersion.get(versionKey) ?: []
            if (built.isEmpty()) {
                return
            }
            def first = built.first()
            if (universalVariantByPackage["${first.group}:${first.artifactId}".toString()]) {
                buildUniversalVariant(first.group, first.artifactId, first.version, built, versionKey, builtByVersion)
                built = builtByVersion.get(versionKey)
            }
            Optional<VersionMetadata> metadata = Optional.empty()
            try {
                metadata = metadataStage.generate(first.group, first.artifactId, first.version, built, expectedClassifiers)
            } catch (Exception e) {
                def tag = "${first.group}:${first.artifactId}:${first.version}"
                logger.withTag(tag).error("Failed to generate version metadata: ${e.class.simpleName}: ${e.message}")
                metadataErrors.add(new PackageConversionException(tag, e))
            }
            builtVersions.add(new BuiltPackageVersion(first.group, first.artifactId, first.version, List.copyOf(built), metadata))
        }

        def itemErrors = variantErrors.stream()
                .filter { it.present }
                .map { it.get() }
                .toList()
        return new PipelineResult(builtVersions, filterResult.errors + itemErrors + metadataErrors)
    }

    private Optional<PackageConversionException> buildVariantJar(WorkItem item,
                                                                 ConcurrentHashMap<String, List<BuiltJar>> builtJars) {
        def pack = item.packageDescription
        def log = logger.withTag(pack)
        try {
            log.verbose("Starting fetch (${pack.version})")
            def resolvedBinary = fetchStage.fetch(item)
            if (resolvedBinary.empty) {
                log.info("Could not resolve sources for this variant")
                return Optional.empty()
            }
            log.verbose("Starting normalize")
            def normalizedBinary = normalizeStage.normalizeToZip(pack, resolvedBinary.get())
            log.verbose("Starting select packaged files")
            def packagedBinary = packagingStage.select(pack, normalizedBinary)
            log.verbose("Starting create maven project stage")
            def wrapperProject = projectStage.createMavenProject(pack, packagedBinary)
            log.verbose("Starting compile JAR")
            def jar = compileStage.compile(wrapperProject)
            def builtJar = new BuiltJar(jar.jarPath, jar.pomPath, jar.group, jar.artifactId, jar.version, jar.classifier,
                    Optional.of(packagedBinary.binaryPath))

            builtJars.compute(versionKey(item)) { k, existing ->
                (existing ?: []) + builtJar
            }
        } catch (Exception e) {
            log.error("Failed to process ${item.version}: ${e.class.simpleName}: ${e.message}")
            return Optional.of(new PackageConversionException(item.packageDescription.fullName, e))
        }
        return Optional.empty()
    }

    private void buildUniversalVariant(String group, String artifactId, String version,
                                       List<BuiltJar> built, String versionKey,
                                       ConcurrentHashMap<String, List<BuiltJar>> builtJars) {
        def log = logger.withTag("${group}:${artifactId}:${version}")
        try {
            Map<String, ResolvedPackageBinary> resourcesByClassifier = built.findAll { jar ->
                jar.classifier != PackageDescription.UNIVERSAL_CLASSIFIER && isPlainPlatformClassifier(jar.classifier)
            }.collectEntries { jar ->
                Path packagedPath = jar.packagedBinaryPath.orElseThrow {
                    new IllegalStateException("Missing packagedBinaryPath for ${group}:${artifactId}:${version}:${jar.classifier}")
                }
                [(jar.classifier): new ResolvedPackageBinary(packagedPath)]
            }

            if (resourcesByClassifier.isEmpty()) {
                log.info "Skipping universal variant: no plain <os>-<arch> classifier was built"
                return
            }

            def pack = new PackageDescription(group, artifactId, version, PackageDescription.UNIVERSAL_CLASSIFIER)
            log.verbose "Starting create universal maven project stage (${resourcesByClassifier.keySet().sort()})"
            def wrapperProject = projectStage.createUniversalMavenProject(pack, resourcesByClassifier)
            log.verbose "Starting compile universal JAR"
            def jar = compileStage.compile(wrapperProject)

            builtJars.compute(versionKey) { k, existing ->
                (existing ?: []) + jar
            }
        } catch (Exception e) {
            log.error("Failed to build universal variant: ${e.class.simpleName}: ${e.message}")
        }
    }

    private static boolean isPlainPlatformClassifier(String classifier) {
        try {
            return PlatformPublication.parse(classifier).releaseSuffix == null
        } catch (IllegalArgumentException ignored) {
            return false
        }
    }

    private static String versionKey(WorkItem item) {
        "${item.group}:${item.artifactId}:${item.version}"
    }
}
