package com.github.joaquimmnetto.binarypublisher.gradle.tasks;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion;
import com.github.joaquimmnetto.binarypublisher.domain.Result;
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;
import com.github.joaquimmnetto.binarypublisher.gradle.GradleLogBackend;
import com.github.joaquimmnetto.binarypublisher.gradle.MavenArtifactPublisher;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.net.URI;
import java.util.List;

/**
 * Publishes artifacts described in {@code manifest.json} to either Maven Local or a Maven
 * repository discovered from Gradle's {@code publishing.repositories} block.
 */
public abstract class PublishBinaryPackagesTask extends DefaultTask {

    public enum TargetMode {
        MAVEN_LOCAL,
        REMOTE
    }

    public PublishBinaryPackagesTask() {
        getOutputs().upToDateWhen(task -> false);
    }

    @Input
    public abstract Property<TargetMode> getTargetMode();

    @InputFile
    public abstract RegularFileProperty getManifestFile();

    @Internal
    public abstract DirectoryProperty getAetherSessionDir();

    @Input
    @Optional
    public abstract Property<URI> getRepositoryUrl();

    @Input
    @Optional
    public abstract Property<Boolean> getAllowInsecureProtocol();

    @Input
    @Optional
    public abstract Property<String> getRepositoryName();

    @Input
    @Optional
    public abstract Property<String> getUsername();

    @Internal
    public abstract Property<String> getPassword();

    @Input
    @Optional
    public abstract Property<String> getUnsupportedCredentialsError();

    @Input
    @Optional
    public abstract Property<String> getMavenRepoLocalProperty();

    @TaskAction
    public void publish() throws IOException {
        var manifestPath = getManifestFile().get().getAsFile().toPath().toAbsolutePath().normalize();
        var versions = BuildManifest.read(manifestPath);
        var coreLogger = Logger.of(new GradleLogBackend(getLogger()));
        var publisher = new MavenArtifactPublisher();

        Result<List<BuiltPackageVersion>, PackageConversionException> result =
                getTargetMode().get() == TargetMode.REMOTE
                        ? publishRemote(publisher, versions, coreLogger)
                        : publishLocal(publisher, versions, coreLogger);

        if (result.hasErrors()) {
            throw new GradleException(formatErrors("Failed to publish binary packages:", result.errors()));
        }
    }

    private Result<List<BuiltPackageVersion>, PackageConversionException> publishRemote(
            MavenArtifactPublisher publisher,
            List<BuiltPackageVersion> versions,
            Logger coreLogger) {
        var repoName = getRepositoryName().getOrElse("<unnamed>");
        var credentialsError = getUnsupportedCredentialsError().getOrNull();
        if (credentialsError != null && !credentialsError.isBlank()) {
            throw new GradleException(credentialsError);
        }
        var remoteUrl = getRepositoryUrl().getOrNull();
        if (remoteUrl == null) {
            throw new GradleException(
                    "Cannot publish binary packages to repository '" + repoName + "': no URL is configured");
        }
        if ("http".equalsIgnoreCase(remoteUrl.getScheme())
                && !Boolean.TRUE.equals(getAllowInsecureProtocol().getOrNull())) {
            throw new GradleException(
                    "Cannot publish binary packages to insecure HTTP repository '" + repoName + "' (" + remoteUrl
                            + "). Set allowInsecureProtocol = true on the repository to opt in.");
        }
        var sessionDir = getAetherSessionDir().get().getAsFile().toPath().toAbsolutePath().normalize();
        return publisher.publishToRemote(
                versions,
                remoteUrl,
                repoName,
                java.util.Optional.ofNullable(getUsername().getOrNull()),
                java.util.Optional.ofNullable(getPassword().getOrNull()),
                sessionDir,
                coreLogger);
    }

    private Result<List<BuiltPackageVersion>, PackageConversionException> publishLocal(
            MavenArtifactPublisher publisher,
            List<BuiltPackageVersion> versions,
            Logger coreLogger) {
        return publisher.publishToMavenLocal(
                versions,
                java.util.Optional.empty(),
                java.util.Optional.ofNullable(getMavenRepoLocalProperty().getOrNull()),
                coreLogger);
    }

    private static String formatErrors(String header, List<PackageConversionException> errors) {
        var sb = new StringBuilder(header);
        for (var error : errors) {
            sb.append("\n  - ").append(error.getPackageName()).append(": ").append(error.getMessage());
        }
        return sb.toString();
    }
}
