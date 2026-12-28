package com.github.joaquimmnetto.binarypublisher.consumer

import com.github.joaquimmnetto.binarypublisher.cli.PublishArtifact
import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.pipeline.CompileAndJarProject
import com.github.joaquimmnetto.binarypublisher.pipeline.CreateWrapperProject
import com.github.joaquimmnetto.binarypublisher.pipeline.GenerateVersionMetadata

import java.nio.file.Path

/** Publishes classified jars plus version metadata for consumer integration tests. */
class ConsumerTestPublishSupport {

    static void publishClassifiersWithMetadata(Path stagingDir, Path publishRepo, Path binary,
                                               String group, String artifactId, String version,
                                               List<String> classifiers) {
        def publish = new PublishArtifact(publishRepo)
        def built = classifiers.collect { classifier ->
            packageAndPublish(stagingDir, publish, binary, group, artifactId, version, classifier)
        }
        def metadata = new GenerateVersionMetadata(stagingDir.resolve('consumer-metadata'))
                .generate(group, artifactId, version, built, classifiers as Set)
        if (metadata.present) {
            publish.publishVersionMetadataLocal(metadata.get())
        }
    }

    private static BuiltJar packageAndPublish(Path stagingDir, PublishArtifact publish,
                                              Path binary, String group, String artifactId,
                                              String version, String classifier) {
        def resolved = new ResolvedPackageBinary(binary)
        def pack = new PackageDescription(group, artifactId, version, classifier)
        def project = new CreateWrapperProject(stagingDir).createMavenProject(pack, resolved)
        def jar = new CompileAndJarProject().compile(project)
        publish.publishVariantJarLocal(jar)
        return jar
    }
}
