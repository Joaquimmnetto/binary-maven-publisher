package org.example.domain

/**
 * The `packages:` section of a declarative config file (see sample_files.yaml). Other
 * top-level sections (publish targets, github auth) aren't modeled yet.
 */
class PackagesConfig {

    final List<PackageDefinition> packages

    PackagesConfig(List<PackageDefinition> packages) {
        this.packages = packages
    }
}
