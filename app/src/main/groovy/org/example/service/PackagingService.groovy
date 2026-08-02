package org.example.service

import org.example.logging.Logger
import org.example.logging.TaggedLogger

import java.nio.file.Path

/**
 * Wraps a single binary variant into a synthetic Maven artifact and publishes it under its real
 * Maven coordinates (groupId:artifactId:version, with the variant's classifier), running the
 * BinaryWrapperProject -> JarBuildService -> MavenPublishingService pipeline end to end.
 */
class PackagingService {

    private final Path stagingDir
    private final Path localRepoOverride
    private final JarBuildService jarBuildService
    private final MavenPublishingService mavenPublishingService

    PackagingService(Path stagingDir, Path localRepoOverride = null,
                      JarBuildService jarBuildService = new JarBuildService()) {
        this.stagingDir = stagingDir
        this.localRepoOverride = localRepoOverride
        this.jarBuildService = jarBuildService
        this.mavenPublishingService = new MavenPublishingService(localRepoOverride)
    }

    void packageAndPublish(Path binaryPath, String artifactGroup, String artifactId, String artifactVersion,
                           String classifier) {
        TaggedLogger logger = Logger.withTag("${artifactGroup}:${artifactId}:${classifier}")
        // The generated wrapper project needs its own filesystem-unique name — one variant's
        // project can't overwrite another's — distinct from the plain Maven artifactId it's
        // published under.
        String stagingName = "${artifactId}-${classifier}"
        def project = new BinaryWrapperProject().with {
            it.name = stagingName
            it.artifactId = artifactId
            it.group = artifactGroup
            it.version = artifactVersion
            it.resources[stagingName] = binaryPath
            return it
        }
        def projDir = stagingDir.resolve(stagingName)
        project.apply(projDir)
        logger.info "-> Successfully generated Maven project ready for upload at: ${projDir.toAbsolutePath()}"

        logger.info "-> Building generated project JAR file: ${projDir.toAbsolutePath()}"
        def jar = jarBuildService.buildJar(projDir, stagingName, artifactVersion)
        def pom = projDir.resolve("pom.xml")

        logger.info "-> Publishing ${jar} to MavenLocal (${localRepoOverride ?: '~/.m2'})"
        mavenPublishingService.publishLocal(pom, jar, artifactGroup, artifactId, artifactVersion, classifier)
    }
}
