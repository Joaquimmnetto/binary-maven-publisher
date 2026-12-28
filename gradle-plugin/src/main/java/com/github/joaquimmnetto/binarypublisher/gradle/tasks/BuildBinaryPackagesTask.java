package com.github.joaquimmnetto.binarypublisher.gradle.tasks;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion;
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;
import com.github.joaquimmnetto.binarypublisher.gradle.GradleLogBackend;
import com.github.joaquimmnetto.binarypublisher.gradle.dsl.BinaryConfigSnapshot;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.pipeline.ExpandPackageVariants;
import com.github.joaquimmnetto.binarypublisher.pipeline.FetchVariantBinary;
import com.github.joaquimmnetto.binarypublisher.pipeline.GithubReleaseService;
import com.github.joaquimmnetto.binarypublisher.pipeline.PackagesPipeline;
import com.github.joaquimmnetto.binarypublisher.pipeline.ResolveGithubVersions;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/**
 * Runs {@code :core}'s {@link PackagesPipeline} at task execution time and emits a build manifest
 * JSON file consumed by the publish tasks.
 */
public abstract class BuildBinaryPackagesTask extends DefaultTask {

    public BuildBinaryPackagesTask() {
        getOutputs().upToDateWhen(task -> false);
    }

    @Input
    public abstract ListProperty<BinaryConfigSnapshot.PackageSnapshot> getPackages();

    @Internal
    public abstract Property<String> getGithubToken();

    @Input
    @org.gradle.api.tasks.Optional
    public abstract Property<String> getGithubApiBaseUrl();

    @Internal
    public abstract DirectoryProperty getStagingDir();

    @Internal
    public abstract DirectoryProperty getDownloadDir();

    @OutputFile
    public abstract RegularFileProperty getManifestFile();

    @TaskAction
    public void build() throws IOException {
        var stagingPath = getStagingDir().get().getAsFile().toPath().toAbsolutePath().normalize();
        var downloadPath = getDownloadDir().get().getAsFile().toPath().toAbsolutePath().normalize();
        var manifestPath = getManifestFile().get().getAsFile().toPath().toAbsolutePath().normalize();

        var coreLogger = Logger.of(new GradleLogBackend(getLogger()));
        var snapshots = getPackages().get();
        Optional<String> token = Optional.ofNullable(getGithubToken().getOrNull()).filter(v -> !v.isBlank());
        var config = BinaryConfigSnapshot.toPackagesConfig(snapshots, token);

        var pipeline = createPipeline(stagingPath, downloadPath, coreLogger);
        var result = pipeline.buildAll(config);
        if (!result.errors().isEmpty()) {
            throw new GradleException(formatErrors("Failed to build binary packages:", result.errors()));
        }

        verifyBuiltPackages(snapshots, result.versions());
        BuildManifest.write(manifestPath, result.versions());
    }

    private PackagesPipeline createPipeline(Path stagingPath, Path downloadPath, Logger coreLogger) {
        Optional<String> apiBaseUrl = normalizeApiBaseUrl(getGithubApiBaseUrl().getOrNull());
        var releaseService = apiBaseUrl
                .map(GithubReleaseService::new)
                .orElseGet(GithubReleaseService::new);

        var resolveStage = new ResolveGithubVersions(releaseService, coreLogger);
        var expandStage = new ExpandPackageVariants(coreLogger);
        var fetchStage = new FetchVariantBinary(downloadPath, false, null, releaseService, coreLogger);
        return new PackagesPipeline(stagingPath, downloadPath, coreLogger, resolveStage, expandStage, fetchStage);
    }

    private static void verifyBuiltPackages(List<BinaryConfigSnapshot.PackageSnapshot> snapshots,
                                            List<BuiltPackageVersion> builtVersions) {
        var builtCoordinates = new HashSet<String>();
        for (var version : builtVersions) {
            builtCoordinates.add(version.group() + ":" + version.artifactId());
        }
        var missingPackages = new ArrayList<String>();
        for (var pkg : snapshots) {
            var coordinate = pkg.group() + ":" + pkg.artifactId();
            if (!builtCoordinates.contains(coordinate)) {
                missingPackages.add(coordinate);
            }
        }
        if (!missingPackages.isEmpty()) {
            throw new GradleException(
                    "No versions were built for binary package(s): " + String.join(", ", missingPackages));
        }
    }

    private static Optional<String> normalizeApiBaseUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Optional.empty();
        }
        var trimmed = rawUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.isEmpty() ? Optional.empty() : Optional.of(trimmed);
    }

    private static String formatErrors(String header, List<PackageConversionException> errors) {
        var sb = new StringBuilder(header);
        for (var error : errors) {
            sb.append("\n  - ").append(error.getPackageName()).append(": ").append(error.getMessage());
        }
        return sb.toString();
    }
}
