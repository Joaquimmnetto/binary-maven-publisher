package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication
import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/**
 * The full packages pipeline: per variant fetch → publish classified jar, then per version
 * finalize aggregator POM and Gradle module metadata.
 */
class PackagesPipeline {

    private final ResolveGithubVersions resolveGithubVersionsStage
    private final ExpandPackageVariants packageVariantsStage
    private final FetchVariantBinary fetchStage
    private final NormalizeArchive normalizeStage
    private final SelectPackagedFiles packagingStage
    private final CreateWrapperProject projectStage
    private final CompileAndJarProject compileStage
    private final PublishArtifact publishStage
    private final FilterPackageVersions versionConstraintStage
    private final FinalizeVersionPublication finalizeStage

    PackagesPipeline(Path stagingDir, Path downloadDir, Path localRepoOverride = null,
                     ResolveGithubVersions resolveGithubVersionsStage = new ResolveGithubVersions(),
                     ExpandPackageVariants packageVariantsStage = new ExpandPackageVariants(),
                     FetchVariantBinary fetchStage = null,
                     NormalizeArchive normalizeStage = new NormalizeArchive(),
                     SelectPackagedFiles packagingStage = new SelectPackagedFiles(),
                     CreateWrapperProject projectStage = null,
                     CompileAndJarProject compileStage = new CompileAndJarProject(),
                     PublishArtifact publishStage = null,
                     FilterPackageVersions versionConstraintStage = new FilterPackageVersions(),
                     FinalizeVersionPublication finalizeStage = null) {
        this.resolveGithubVersionsStage = resolveGithubVersionsStage
        this.packageVariantsStage = packageVariantsStage
        this.fetchStage = fetchStage ?: new FetchVariantBinary(downloadDir)
        this.normalizeStage = normalizeStage
        this.packagingStage = packagingStage
        this.projectStage = projectStage ?: new CreateWrapperProject(stagingDir)
        this.compileStage = compileStage
        this.publishStage = publishStage ?: new PublishArtifact(localRepoOverride)
        this.versionConstraintStage = versionConstraintStage
        Path metadataStaging = stagingDir.resolve('version-metadata')
        this.finalizeStage = finalizeStage ?: new FinalizeVersionPublication(metadataStaging, this.publishStage)
    }

    List<PackageConversionException> publishAll(PackagesConfig config) {
        def resolvedConfig = resolveGithubVersionsStage.resolve(config)
        def filterResult = versionConstraintStage.filter(resolvedConfig)
        def workItems = packageVariantsStage.expand(filterResult.config)
        Logger.verbose "Expanded ${workItems.size()} work item(s)"

        def publishedByVersion = new ConcurrentHashMap<String, List<PublishedClassifierJar>>()
        def variantErrors = workItems.stream()
                .parallel()
                .map { publishVariantJar(it, publishedByVersion) }
                .toList()
        def expectedByVersion = workItems.groupBy { versionKey(it) }
                .collectEntries { key, items -> [(key): items.collect { it.variant.classifier() } as Set] }
        def universalVariantByPackage = filterResult.config.packages
                .collectEntries { ["${it.group}:${it.artifactId}".toString(), it.universalVariant] }
        expectedByVersion.each { String versionKey, Set<String> expectedClassifiers ->
            def published = publishedByVersion.get(versionKey) ?: []
            if (published.isEmpty()) {
                return
            }
            def first = published.first()
            if (universalVariantByPackage["${first.group}:${first.artifactId}".toString()]) {
                buildUniversalVariant(first.group, first.artifactId, first.version, published, versionKey, publishedByVersion)
                published = publishedByVersion.get(versionKey)
            }
            finalizeStage.finalizeVersion(first.group, first.artifactId, first.version, published, expectedClassifiers)
        }

        def itemErrors = variantErrors.stream()
                .filter { it.present }
                .map { it.get() }
                .toList()
        return filterResult.errors + itemErrors
    }

    private Optional<PackageConversionException> publishVariantJar(WorkItem item,
                                                                   ConcurrentHashMap<String, List<PublishedClassifierJar>> publishedJars) {
        def pack = item.packageDescription
        def logger = Logger.withTag(pack)
        try {
            logger.verbose("Starting fetch (${pack.version})")
            def resolvedBinary = fetchStage.fetch(item)
            if (resolvedBinary.empty) {
                logger.info("Could not resolve sources for this variant")
                return Optional.empty()
            }
            logger.verbose("Starting normalize")
            def normalizedBinary = normalizeStage.normalizeToZip(pack, resolvedBinary.get())
            logger.verbose("Starting select packaged files")
            def packagedBinary = packagingStage.select(pack, normalizedBinary)
            logger.verbose("Starting create maven project stage")
            def wrapperProject = projectStage.crateMavenProject(pack, packagedBinary)
            logger.verbose("Starting compile JAR")
            def jar = compileStage.compile(wrapperProject)
            logger.verbose("Starting publish variant jar to local maven")
            publishStage.publishVariantJarLocal(jar)

            publishedJars.compute(versionKey(item)) { k, existing ->
                def list = existing ?: []
                list + new PublishedClassifierJar(
                        pack.group, pack.artifactId, pack.version,
                        pack.classifier,
                        packagedBinary.binaryPath,
                        jar.jarPath)
            }
        } catch (Exception e) {
            logger.error("Failed to process ${item.version}: ${e.class.simpleName}: ${e.message}")
            e.printStackTrace()
            return Optional.of(new PackageConversionException(item.packageDescription.fullName, e))
        }
        return Optional.empty()
    }

    /**
     * Builds and publishes the additive {@code universal} classifier for one group:artifactId:
     * version, bundling every already-packaged, plain {@code <os>-<arch>} binary published so far
     * (release-suffixed classifiers like {@code -musl} are excluded — the installer can't reliably
     * disambiguate them at runtime). Reuses each variant's already-selected artifact
     * ({@link PublishedClassifierJar#artifact}) rather than re-fetching/re-normalizing anything.
     * Failure here is caught and logged like any other per-item failure — it must never take down
     * the per-platform jars or version finalization for the rest of this version.
     */
    private void buildUniversalVariant(String group, String artifactId, String version,
                                       List<PublishedClassifierJar> published, String versionKey,
                                       ConcurrentHashMap<String, List<PublishedClassifierJar>> publishedJars) {
        def logger = Logger.withTag("${group}:${artifactId}:${version}")
        try {
            Map<String, ResolvedPackageBinary> resourcesByClassifier = published.findAll { jar ->
                jar.classifier != PackageDescription.UNIVERSAL_CLASSIFIER && isPlainPlatformClassifier(jar.classifier)
            }.collectEntries { jar -> [(jar.classifier): new ResolvedPackageBinary(jar.artifact)] }

            if (resourcesByClassifier.isEmpty()) {
                logger.info "Skipping universal variant: no plain <os>-<arch> classifier was published"
                return
            }

            def pack = new PackageDescription(group, artifactId, version, PackageDescription.UNIVERSAL_CLASSIFIER)
            logger.verbose "Starting create universal maven project stage (${resourcesByClassifier.keySet().sort()})"
            def wrapperProject = projectStage.crateUniversalMavenProject(pack, resourcesByClassifier)
            logger.verbose "Starting compile universal JAR"
            def jar = compileStage.compile(wrapperProject)
            logger.verbose "Starting publish universal variant jar to local maven"
            publishStage.publishVariantJarLocal(jar)

            publishedJars.compute(versionKey) { k, existing ->
                (existing ?: []) + new PublishedClassifierJar(
                        group, artifactId, version, PackageDescription.UNIVERSAL_CLASSIFIER,
                        jar.jarPath, jar.jarPath)
            }
        } catch (Exception e) {
            logger.error("Failed to build universal variant: ${e.class.simpleName}: ${e.message}")
            e.printStackTrace()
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
