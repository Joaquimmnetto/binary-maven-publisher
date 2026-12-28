package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication
import org.apache.maven.model.Activation
import org.apache.maven.model.Dependency
import org.apache.maven.model.Model
import org.apache.maven.model.Profile
import org.apache.maven.model.io.xpp3.MavenXpp3Writer

import java.nio.file.Files
import java.nio.file.Path

/**
 * Writes a version-level aggregator POM ({@code packaging=pom}) with one OS-activated profile per
 * published classifier, each depending on the matching classified jar. The
 * {@link PackageDescription#UNIVERSAL_CLASSIFIER} classifier, if published, gets a manual-only
 * profile instead of going through {@link PlatformPublication} — it isn't platform-specific
 * (parsing it as {@code <os>-<arch>} would throw) and is meant to be resolved only by an explicit
 * classifier request, not auto-activated for any host.
 */
class GenerateAggregatorPom {

    Path generate(String groupId, String artifactId, String version, List<String> classifiers, Path outputDir) {
        def model = new Model()
        model.modelVersion = '4.0.0'
        model.groupId = groupId
        model.artifactId = artifactId
        model.version = version
        model.packaging = 'pom'
        model.name = 'Platform aggregator'
        model.description = 'OS-activated profiles selecting the classified wrapper jar for this host'

        model.profiles = classifiers.toSorted().collect { classifier ->
            def profile = new Profile()
            profile.id = classifier
            if (classifier == PackageDescription.UNIVERSAL_CLASSIFIER) {
                def activation = new Activation()
                activation.activeByDefault = false
                profile.activation = activation
            } else {
                profile.activation = PlatformPublication.parse(classifier).mavenProfileActivation()
            }
            def dep = new Dependency()
            dep.groupId = groupId
            dep.artifactId = artifactId
            dep.version = version
            dep.classifier = classifier
            dep.type = 'jar'
            profile.dependencies = [dep]
            profile
        }

        Files.createDirectories(outputDir)
        Path pomPath = outputDir.resolve("${artifactId}-${version}.pom")
        pomPath.toFile().withWriter('UTF-8') { writer ->
            new MavenXpp3Writer().write(writer, model)
        }
        return pomPath
    }
}
