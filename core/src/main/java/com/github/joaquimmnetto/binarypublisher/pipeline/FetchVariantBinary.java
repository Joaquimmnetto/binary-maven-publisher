package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef;
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary;
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary;
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource;
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Fetches one work item's binary — using a local {@code path} as-is, or trying each declared
 * remote source ({@code url} / {@code github_release}) in order until one succeeds.
 */
public class FetchVariantBinary {

    private final Path downloadDir;
    private final boolean ignoreMissingSources;
    private final BinaryDownloadService downloadService;
    private final GithubReleaseService githubReleaseService;
    private final Logger logger;

    public FetchVariantBinary(Path downloadDir) {
        this(downloadDir, true, null, null, null);
    }

    public FetchVariantBinary(Path downloadDir, boolean ignoreMissingSources) {
        this(downloadDir, ignoreMissingSources, null, null, null);
    }

    public FetchVariantBinary(Path downloadDir, boolean ignoreMissingSources, BinaryDownloadService downloadService) {
        this(downloadDir, ignoreMissingSources, downloadService, null, null);
    }

    public FetchVariantBinary(Path downloadDir, boolean ignoreMissingSources,
                              BinaryDownloadService downloadService,
                              GithubReleaseService githubReleaseService) {
        this(downloadDir, ignoreMissingSources, downloadService, githubReleaseService, null);
    }

    public FetchVariantBinary(Path downloadDir, boolean ignoreMissingSources,
                              BinaryDownloadService downloadService,
                              GithubReleaseService githubReleaseService,
                              Logger logger) {
        this.downloadDir = downloadDir;
        this.ignoreMissingSources = ignoreMissingSources;
        this.downloadService = downloadService != null ? downloadService : new BinaryDownloadService();
        this.githubReleaseService = githubReleaseService != null ? githubReleaseService : new GithubReleaseService();
        this.logger = logger != null ? logger : new Logger();
    }

    public Optional<ResolvedPackageBinary> fetch(WorkItem item) {
        VariantBinary variant = item.variant();
        TaggedLogger log = logger.withTag(item.packageDescription());
        if (variant.isLocal()) {
            return fetchLocal(item, log);
        }
        return fetchRemoteSources(item, log);
    }

    private Optional<ResolvedPackageBinary> fetchLocal(WorkItem item, TaggedLogger log) {
        String classifier = item.variant().classifier();
        Path binaryPath = item.variant().resolvePath(item.version());
        if (!Files.exists(binaryPath)) {
            log.error("local path " + binaryPath + " does not exist");
            if (ignoreMissingSources) {
                return Optional.empty();
            }
            throw new IllegalArgumentException("local path " + binaryPath + " does not exist");
        }
        log.info("Using local binary for " + classifier + ":" + item.version() + " at " + binaryPath);
        try {
            log.verbose(binaryPath + " is " + Files.size(binaryPath) + " byte(s)");
        } catch (IOException e) {
            log.verbose("Could not read size of " + binaryPath + ": " + e.getMessage());
        }
        return Optional.of(new ResolvedPackageBinary(binaryPath, item.packaging()));
    }

    private Optional<ResolvedPackageBinary> fetchRemoteSources(WorkItem item, TaggedLogger log) {
        List<VariantRemoteSource> sources = item.variant().remoteSources();
        List<String> failures = new ArrayList<>();
        for (VariantRemoteSource source : sources) {
            try {
                ResolvedPackageBinary resolved = fetchSingleRemoteSource(item, source, log);
                log.info("Resolved using source " + source.kind() + ": " + source.template());
                return Optional.of(resolved);
            } catch (Exception e) {
                failures.add(source.describe() + ": " + e.getMessage());
                log.error("Source " + source.describe() + " has failed: "
                        + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        if (ignoreMissingSources) {
            return Optional.empty();
        }
        if (sources.isEmpty()) {
            throw new IllegalArgumentException("No remote sources declared");
        }
        StringBuilder details = new StringBuilder();
        for (String failure : failures) {
            details.append("\t").append(failure).append('\n');
        }
        throw new IllegalArgumentException("All " + sources.size() + " remote source(s) failed: \n" + details);
    }

    private ResolvedPackageBinary fetchSingleRemoteSource(WorkItem item, VariantRemoteSource source,
                                                          TaggedLogger log) throws IOException {
        if (source.kind() == VariantRemoteSource.Kind.URL) {
            return fetchRemoteUrl(item, source.template(), log);
        }
        return fetchRemoteGithub(item, source.template(), log);
    }

    private ResolvedPackageBinary fetchRemoteUrl(WorkItem item, String urlTemplate, TaggedLogger log) throws IOException {
        String classifier = item.variant().classifier();
        URI url = item.variant().resolveUrl(item.version(), urlTemplate);
        Path destination = downloadDir.resolve(item.artifactId()).resolve(item.version()).resolve(classifier)
                .resolve(fileName(url));

        if (Files.exists(destination)) {
            log.info("Using cached download for " + classifier + ":" + item.version() + " at " + destination);
            return new ResolvedPackageBinary(destination, item.packaging());
        }

        log.info("Downloading " + classifier + ":" + item.version() + " from " + url + " to " + destination);
        log.verbose("Destination: " + destination);
        Path binaryPath = downloadService.download(url, destination);
        log.verbose("Downloaded " + Files.size(binaryPath) + " byte(s) to " + binaryPath);
        return new ResolvedPackageBinary(binaryPath, item.packaging());
    }

    private ResolvedPackageBinary fetchRemoteGithub(WorkItem item, String githubReleaseTemplate, TaggedLogger log)
            throws IOException {
        String classifier = item.variant().classifier();
        GithubAssetRef asset = item.variant().resolveGithubAsset(item.version(), githubReleaseTemplate);
        Path destination = downloadDir.resolve(item.artifactId()).resolve(item.version()).resolve(classifier)
                .resolve(asset.assetName());

        if (Files.exists(destination)) {
            log.info("Using cached download for " + classifier + ":" + item.version() + " at " + destination);
            return new ResolvedPackageBinary(destination, item.packaging());
        }

        log.info("Downloading " + classifier + ":" + item.version() + " from GitHub release "
                + item.githubRepo() + "@" + asset.tag());
        log.verbose("Asset: " + asset.assetName() + ", destination: " + destination);
        Path binaryPath = githubReleaseService.downloadAsset(item.githubRepo(), asset, destination, item.githubToken());
        log.verbose("Downloaded " + Files.size(binaryPath) + " byte(s) to " + binaryPath);
        return new ResolvedPackageBinary(binaryPath, item.packaging());
    }

    private static String fileName(URI url) {
        String path = url.getPath();
        return path.substring(path.lastIndexOf('/') + 1);
    }
}
