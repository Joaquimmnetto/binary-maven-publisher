package org.example.pipeline

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.logging.Logger
import org.example.logging.TaggedLogger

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
        if (!pkg.versionsFromGithub) {
            return pkg
        }
        TaggedLogger logger = Logger.withTag("${pkg.group}:${pkg.artifactId}")
        if (!pkg.githubRepo) {
            logger.info "-> Skipping GitHub version discovery — no github repo configured"
            return pkg
        }
        List<String> versions = releaseService.listReleaseVersions(pkg.githubRepo, githubToken)
        logger.info "-> Discovered ${versions.size()} version(s) from GitHub releases for ${pkg.githubRepo}"
        pkg.withVersions(versions)
    }
}
