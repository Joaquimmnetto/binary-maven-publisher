package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition;
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig;
import com.github.joaquimmnetto.binarypublisher.domain.Result;
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * Fills in the versions list for packages declaring {@code versions: { from_github: true }} by
 * listing a repo's release versions via {@link GithubReleaseService}.
 */
public class ResolveGithubVersions {

    private final GithubReleaseService releaseService;
    private final Logger logger;

    public ResolveGithubVersions() {
        this(null, null);
    }

    public ResolveGithubVersions(GithubReleaseService releaseService) {
        this(releaseService, null);
    }

    public ResolveGithubVersions(GithubReleaseService releaseService, Logger logger) {
        this.releaseService = releaseService != null ? releaseService : new GithubReleaseService();
        this.logger = logger != null ? logger : new Logger();
    }

    public Result<PackagesConfig, PackageConversionException> resolve(PackagesConfig config) {
        var packages = new ArrayList<PackageDefinition>(config.packages().size());
        var errors = new ArrayList<PackageConversionException>();
        for (var pkg : config.packages()) {
            packages.add(resolvePackage(pkg, config.githubToken(), errors));
        }
        return Result.of(new PackagesConfig(packages, config.githubToken()), errors);
    }

    private PackageDefinition resolvePackage(PackageDefinition pkg, String githubToken,
                                             List<PackageConversionException> errors) {
        var tag = pkg.group() + ":" + pkg.artifactId();
        var log = logger.withTag(tag);
        if (!pkg.versionsFromGithub()) {
            log.verbose("Using explicit versions: " + pkg.versions());
            return pkg;
        }
        if (!pkg.versions().isEmpty()) {
            log.info("Warning: both explicit versions and versionsFromGithub are set; using explicit versions: "
                    + pkg.versions());
            return pkg;
        }
        if (pkg.githubRepo() == null || pkg.githubRepo().isEmpty()) {
            log.info("Skipping GitHub version discovery — no github repo configured");
            return pkg;
        }
        try {
            var versions = releaseService.listReleaseVersions(pkg.githubRepo(), githubToken);
            log.info("Discovered " + versions.size() + " version(s) from GitHub releases for " + pkg.githubRepo());
            log.verbose("Discovered versions: " + versions);
            return pkg.withVersions(versions);
        } catch (Exception e) {
            log.error("Failed to discover versions from " + pkg.githubRepo() + ": "
                    + e.getClass().getSimpleName() + ": " + e.getMessage());
            errors.add(new PackageConversionException(tag, e));
            return pkg;
        }
    }
}
