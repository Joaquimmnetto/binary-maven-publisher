package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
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
        expectedByVersion.each { String versionKey, Set<String> expectedClassifiers ->
            def published = publishedByVersion.get(versionKey) ?: []
            if (published.isEmpty()) {
                return
            }
            def first = published.first()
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

    private static String versionKey(WorkItem item) {
        "${item.group}:${item.artifactId}:${item.version}"
    }
}
