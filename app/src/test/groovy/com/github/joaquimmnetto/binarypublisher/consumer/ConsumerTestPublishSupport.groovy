package com.github.joaquimmnetto.binarypublisher.consumer

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.pipeline.CompileAndJarProject
import com.github.joaquimmnetto.binarypublisher.pipeline.CreateWrapperProject
import com.github.joaquimmnetto.binarypublisher.pipeline.FinalizeVersionPublication
import com.github.joaquimmnetto.binarypublisher.pipeline.PublishArtifact

import java.nio.file.Path

/** Publishes classified jars plus version metadata for consumer integration tests. */
class ConsumerTestPublishSupport {

    static void publishClassifiersWithMetadata(Path stagingDir, Path publishRepo, Path binary,
                                               String group, String artifactId, String version,
                                               List<String> classifiers) {
        def publish = new PublishArtifact(publishRepo)
        def published = classifiers.collect { classifier ->
            packageAndPublish(stagingDir, publish, binary, group, artifactId, version, classifier)
        }
        new FinalizeVersionPublication(stagingDir.resolve('consumer-metadata'), publish)
                .finalizeVersion(group, artifactId, version, published, classifiers as Set)
    }

    private static PublishedClassifierJar packageAndPublish(Path stagingDir, PublishArtifact publish,
                                                            Path binary, String group, String artifactId,
                                                            String version, String classifier) {
        def resolved = new ResolvedPackageBinary(binary)
        def pack = new PackageDescription(group, artifactId, version, classifier)
        def project = new CreateWrapperProject(stagingDir).crateMavenProject(pack, resolved)
        def jar = new CompileAndJarProject().compile(project)
        publish.publishVariantJarLocal(jar)
        return new PublishedClassifierJar(group, artifactId, version, classifier, jar.jarPath, jar.jarPath)
    }
}
