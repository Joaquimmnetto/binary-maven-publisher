package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication;
import org.apache.maven.model.Activation;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Profile;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes a version-level aggregator POM ({@code packaging=pom}) with one OS-activated profile per
 * built classifier.
 */
public class GenerateAggregatorPom {

    public Path generate(String groupId, String artifactId, String version, List<String> classifiers, Path outputDir)
            throws IOException {
        Model model = new Model();
        model.setModelVersion("4.0.0");
        model.setGroupId(groupId);
        model.setArtifactId(artifactId);
        model.setVersion(version);
        model.setPackaging("pom");
        model.setName("Platform aggregator");
        model.setDescription("OS-activated profiles selecting the classified wrapper jar for this host");

        List<String> sortedClassifiers = classifiers.stream().sorted().toList();
        List<Profile> profiles = new ArrayList<>(sortedClassifiers.size());
        for (String classifier : sortedClassifiers) {
            Profile profile = new Profile();
            profile.setId(classifier);
            if (PackageDescription.UNIVERSAL_CLASSIFIER.equals(classifier)) {
                Activation activation = new Activation();
                activation.setActiveByDefault(false);
                profile.setActivation(activation);
            } else {
                profile.setActivation(PlatformPublication.parse(classifier).mavenProfileActivation());
            }
            Dependency dep = new Dependency();
            dep.setGroupId(groupId);
            dep.setArtifactId(artifactId);
            dep.setVersion(version);
            dep.setClassifier(classifier);
            dep.setType("jar");
            profile.setDependencies(List.of(dep));
            profiles.add(profile);
        }
        model.setProfiles(profiles);

        Files.createDirectories(outputDir);
        Path pomPath = outputDir.resolve(artifactId + "-" + version + ".pom");
        try (Writer writer = Files.newBufferedWriter(pomPath, StandardCharsets.UTF_8)) {
            new MavenXpp3Writer().write(writer, model);
        }
        return pomPath;
    }
}
