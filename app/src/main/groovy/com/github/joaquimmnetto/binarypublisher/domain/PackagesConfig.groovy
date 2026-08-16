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
        this.packages = packages
        this.githubToken = githubToken
    }
}
