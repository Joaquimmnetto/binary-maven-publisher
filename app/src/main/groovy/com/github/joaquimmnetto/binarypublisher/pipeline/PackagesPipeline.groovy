package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException
import com.github.joaquimmnetto.binarypublisher.logging.Logger

import java.nio.file.Path

/**
 * The full packages pipeline, run once per package/version/variant: resolve any GitHub-discovered
 * versions, narrow each package's versions by its versionConstraint (if any), expand the config
 * into work items, then for each one — fetch, normalize, scaffold, compile, and publish. See
 * CLAUDE.md for the full stage list and rationale.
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

    PackagesPipeline(Path stagingDir, Path downloadDir, Path localRepoOverride = null,
                     ResolveGithubVersions resolveGithubVersionsStage = new ResolveGithubVersions(),
                     ExpandPackageVariants packageVariantsStage = new ExpandPackageVariants(),
                     FetchVariantBinary fetchStage = null,
                     NormalizeArchive normalizeStage = new NormalizeArchive(),
                     SelectPackagedFiles packagingStage = new SelectPackagedFiles(),
                     CreateWrapperProject projectStage = null,
                     CompileAndJarProject compileStage = new CompileAndJarProject(),
                     PublishArtifact publishStage = null,
                     FilterPackageVersions versionConstraintStage = new FilterPackageVersions()) {
        this.resolveGithubVersionsStage = resolveGithubVersionsStage
        this.packageVariantsStage = packageVariantsStage
        this.fetchStage = fetchStage ?: new FetchVariantBinary(downloadDir)
        this.normalizeStage = normalizeStage
        this.packagingStage = packagingStage
        this.projectStage = projectStage ?: new CreateWrapperProject(stagingDir)
        this.compileStage = compileStage
        this.publishStage = publishStage ?: new PublishArtifact(localRepoOverride)
        this.versionConstraintStage = versionConstraintStage
    }

    List<PackageConversionException> publishAll(PackagesConfig config) {
        def resolvedConfig = resolveGithubVersionsStage.resolve(config)
        def filterResult = versionConstraintStage.filter(resolvedConfig)
        def workItems = packageVariantsStage.expand(filterResult.config)
        Logger.verbose "Expanded ${workItems.size()} work item(s)"
        //we resolve the stream here to ensure every entry will run
        def maybeErrors = workItems.stream()
                .parallel()
                .map {publishOne(it) }
                .toList()
        //then we check for potential errors
        def itemErrors = maybeErrors.stream()
                .filter { it.present }
                .map    { it.get()   }
                .toList()
        return filterResult.errors + itemErrors
    }

    /**
     * One item's failure (a download error, a compile error, ...) must not abort the rest of the
     * run — every stage call here is wrapped so an exception is logged and this item is skipped,
     * leaving every other work item unaffected.
     */
    private Optional<PackageConversionException> publishOne(WorkItem item) {
        def logger = Logger.withTag(item.fullName)
        try {
            logger.verbose("-> Starting fetch (${item.version})")
            def resolvedBinary = fetchStage.fetch(item)
            if (resolvedBinary == null) {
                logger.verbose "-> Fetch returned nothing, skipping this item"
                return Optional.of(
                        new PackageConversionException(item.fullName, "Fetch returned nothing, skipping this item")
                )
            }
            logger.verbose("-> Starting normalize")
            def normalizedBinary = normalizeStage.normalizeToZip(resolvedBinary)
            logger.verbose("-> Starting select packaged files")
            def packagedBinary = packagingStage.select(normalizedBinary)
            logger.verbose("-> Starting create maven project stage")
            def wrapperProject = projectStage.crateMavenProject(packagedBinary)
            logger.verbose("-> Starting compile JAR")
            def jar = compileStage.compile(wrapperProject)
            logger.verbose("-> Starting publish jar to local maven")
            publishStage.publishLocal(jar)
        } catch (Exception e) {
            logger.error("-> Failed to process ${item.version}: ${e.class.simpleName}: ${e.message}")
            e.printStackTrace()
            return Optional.of(new PackageConversionException(item.fullName, e))
        }
        return Optional.empty()
    }
}
