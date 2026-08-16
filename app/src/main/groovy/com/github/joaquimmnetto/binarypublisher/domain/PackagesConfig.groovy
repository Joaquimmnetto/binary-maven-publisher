package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

/**
 * The `packages:` section of a declarative config file (see sample_files.yaml), plus the
 * top-level `github:` bearer token (already resolved against its env fallback — see
 * {@code ReadPackagesConfig}) used to authenticate `github_release` fetches and GitHub version
 * discovery. Other top-level sections (publish targets) aren't modeled yet.
 */
@EqualsAndHashCode
class PackagesConfig {

    final List<PackageDefinition> packages
    final String githubToken

    PackagesConfig(List<PackageDefinition> packages, String githubToken = null) {
        Objects.requireNonNull(packages)
        this.packages = packages
        this.githubToken = githubToken
    }

    /** The packages in this config not already present (by value) in {@code other} — used by
     * daemon mode to republish only what changed since the last time the config was read. */
    PackagesConfig diff(PackagesConfig other) {
        def diffPackages = packages.minus(other.packages)
        return new PackagesConfig(diffPackages, githubToken)
    }
}
