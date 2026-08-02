package org.example.pipeline

import org.example.domain.PackagesConfig
import org.example.domain.WorkItem
import org.example.logging.Logger

import java.nio.file.Path

/**
 * The full packages pipeline, run once per package/version/variant: resolve any GitHub-discovered
 * versions, expand the config into work items, then for each one — fetch, normalize, scaffold,
 * compile, and publish. See CLAUDE.md for the full stage list and rationale.
 */
class PackagesPipeline {

    private final ResolveGithubVersions resolveGithubVersionsStage
    private final ExpandPackageVariants expandStage
    private final FetchVariantBinary fetchStage
    private final NormalizeArchive normalizeStage
    private final ScaffoldWrapperProject scaffoldStage
    private final CompileAndJarProject compileStage
    private final PublishArtifact publishStage

    PackagesPipeline(Path stagingDir, Path downloadDir, Path localRepoOverride = null,
                      ResolveGithubVersions resolveGithubVersionsStage = new ResolveGithubVersions(),
                      ExpandPackageVariants expandStage = new ExpandPackageVariants(),
                      FetchVariantBinary fetchStage = null,
                      NormalizeArchive normalizeStage = new NormalizeArchive(),
                      ScaffoldWrapperProject scaffoldStage = null,
                      CompileAndJarProject compileStage = new CompileAndJarProject(),
                      PublishArtifact publishStage = null) {
        this.resolveGithubVersionsStage = resolveGithubVersionsStage
        this.expandStage = expandStage
        this.fetchStage = fetchStage ?: new FetchVariantBinary(downloadDir)
        this.normalizeStage = normalizeStage
        this.scaffoldStage = scaffoldStage ?: new ScaffoldWrapperProject(stagingDir)
        this.compileStage = compileStage
        this.publishStage = publishStage ?: new PublishArtifact(localRepoOverride)
    }

    void publishAll(PackagesConfig config) {
        def resolvedConfig = resolveGithubVersionsStage.resolve(config)
        def workItems = expandStage.expand(resolvedConfig)
        Logger.verbose "Expanded ${workItems.size()} work item(s)"
        workItems.stream().parallel().forEach { publishOne(it) }
    }

    /**
     * One item's failure (a download error, a compile error, ...) must not abort the rest of the
     * run — every stage call here is wrapped so an exception is logged and this item is skipped,
     * leaving every other work item unaffected.
     */
    private void publishOne(WorkItem item) {
        def logger = Logger.withTag("${item.group}:${item.artifactId}:${item.variant.classifier()}")
        try {
            logger.verbose "-> Starting fetch (${item.version})"
            def resolved = fetchStage.fetch(item)
            if (resolved == null) {
                logger.verbose "-> Fetch returned nothing, skipping this item"
                return
            }
            logger.verbose "-> Starting normalize"
            def normalized = normalizeStage.normalize(resolved)
            logger.verbose "-> Starting scaffold"
            def project = scaffoldStage.scaffold(normalized)
            logger.verbose "-> Starting compile"
            def jar = compileStage.compile(project)
            logger.verbose "-> Starting publish"
            publishStage.publishLocal(jar)
        } catch (Exception e) {
            logger.error "-> Failed to process ${item.version}: ${e.class.simpleName}: ${e.message}"
        }
    }
}
