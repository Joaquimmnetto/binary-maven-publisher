package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

/**
 * Fills in the versions list for packages declaring `versions: { from_github: true }` by listing
 * a repo's release versions via {@link GithubReleaseService}, before {@link ExpandPackageVariants}
 * runs — which only ever consumes an already-resolved list of versions and never talks to the
 * network itself. A package with an explicit `versions:` list is left alone even if it also
 * declares a `github:` repo.
 */
class ResolveGithubVersions {

    private final GithubReleaseService releaseService
    private final Logger logger

    ResolveGithubVersions(GithubReleaseService releaseService = null, Logger logger = null) {
        this.releaseService = releaseService ?: new GithubReleaseService()
        this.logger = logger ?: new Logger()
    }

    PackagesConfig resolve(PackagesConfig config) {
        List<PackageDefinition> packages = config.packages.collect { resolvePackage(it, config.githubToken) }
        new PackagesConfig(packages, config.githubToken)
    }

    private PackageDefinition resolvePackage(PackageDefinition pkg, String githubToken) {
        TaggedLogger log = logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (!pkg.versionsFromGithub) {
            log.verbose "Using explicit versions: ${pkg.versions}"
            return pkg
        }
        if (!pkg.githubRepo) {
            log.info "Skipping GitHub version discovery — no github repo configured"
            return pkg
        }
        try {
            List<String> versions = releaseService.listReleaseVersions(pkg.githubRepo, githubToken)
            log.info "Discovered ${versions.size()} version(s) from GitHub releases for ${pkg.githubRepo}"
            log.verbose "Discovered versions: ${versions}"
            return pkg.withVersions(versions)
        } catch (Exception e) {
            log.error "Failed to discover versions from ${pkg.githubRepo}: ${e.class.simpleName}: ${e.message}"
            return pkg
        }
    }
}
