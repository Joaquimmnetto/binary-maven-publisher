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
 * declares a `github:` repo — the two are independent, since a package's binaries can come from
 * GitHub releases without also using GitHub to discover which versions exist.
 */
class ResolveGithubVersions {

    private final GithubReleaseService releaseService

    ResolveGithubVersions(GithubReleaseService releaseService = new GithubReleaseService()) {
        this.releaseService = releaseService
    }

    PackagesConfig resolve(PackagesConfig config) {
        List<PackageDefinition> packages = config.packages.collect { resolvePackage(it, config.githubToken) }
        new PackagesConfig(packages, config.githubToken)
    }

    private PackageDefinition resolvePackage(PackageDefinition pkg, String githubToken) {
        TaggedLogger logger = Logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (!pkg.versionsFromGithub) {
            logger.verbose "-> Using explicit versions: ${pkg.versions}"
            return pkg
        }
        if (!pkg.githubRepo) {
            logger.info "-> Skipping GitHub version discovery — no github repo configured"
            return pkg
        }
        try {
            List<String> versions = releaseService.listReleaseVersions(pkg.githubRepo, githubToken)
            logger.info "-> Discovered ${versions.size()} version(s) from GitHub releases for ${pkg.githubRepo}"
            logger.verbose "-> Discovered versions: ${versions}"
            return pkg.withVersions(versions)
        } catch (Exception e) {
            // One repo's GitHub API failure (rate limit, network error, ...) must not abort
            // version discovery for every other package — leave this one with no versions,
            // which ExpandPackageVariants already skips (logged) rather than failing the run.
            logger.error "-> Failed to discover versions from ${pkg.githubRepo}: ${e.class.simpleName}: ${e.message}"
            return pkg
        }
    }
}
