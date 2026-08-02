package org.example.pipeline

import org.example.domain.PackagesConfig
import org.example.domain.WorkItem

import java.nio.file.Path

/**
 * The full packages pipeline, run once per package/version/variant: read a declarative config
 * (see sample_files.yaml), expand it into work items, then for each one — fetch, normalize,
 * scaffold, compile, and publish. See CLAUDE.md for the full stage list and rationale.
 */
class PackagesPipeline {

    private final ExpandPackageVariants expandStage
    private final FetchVariantBinary fetchStage
    private final NormalizeArchive normalizeStage
    private final ScaffoldWrapperProject scaffoldStage
    private final CompileAndJarProject compileStage
    private final PublishArtifact publishStage

    PackagesPipeline(Path stagingDir, Path downloadDir, Path localRepoOverride = null,
                      ExpandPackageVariants expandStage = new ExpandPackageVariants(),
                      FetchVariantBinary fetchStage = null,
                      NormalizeArchive normalizeStage = new NormalizeArchive(),
                      ScaffoldWrapperProject scaffoldStage = null,
                      CompileAndJarProject compileStage = new CompileAndJarProject(),
                      PublishArtifact publishStage = null) {
        this.expandStage = expandStage
        this.fetchStage = fetchStage ?: new FetchVariantBinary(downloadDir)
        this.normalizeStage = normalizeStage
        this.scaffoldStage = scaffoldStage ?: new ScaffoldWrapperProject(stagingDir)
        this.compileStage = compileStage
        this.publishStage = publishStage ?: new PublishArtifact(localRepoOverride)
    }

    void publishAll(PackagesConfig config) {
        def workItems = expandStage.expand(config)
        workItems.each { publishOne(it) }
    }

    private void publishOne(WorkItem item) {
        def resolved = fetchStage.fetch(item)
        if (resolved == null) {
            return
        }
        def normalized = normalizeStage.normalize(resolved)
        def project = scaffoldStage.scaffold(normalized)
        def jar = compileStage.compile(project)
        publishStage.publishLocal(jar)
    }
}
