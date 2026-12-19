package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.List;
import java.util.Objects;

/**
 * The {@code packages:} section of a declarative config file, plus the optional GitHub bearer token.
 */
public record PackagesConfig(List<PackageDefinition> packages, String githubToken) {

    public PackagesConfig {
        Objects.requireNonNull(packages, "packages cannot be null");
        packages = List.copyOf(packages);
    }

    public PackagesConfig(List<PackageDefinition> packages) {
        this(packages, null);
    }

    /** The packages in this config not already present (by value) in {@code other}. */
    public PackagesConfig diff(PackagesConfig other) {
        List<PackageDefinition> diffPackages = packages.stream()
                .filter(p -> !other.packages().contains(p))
                .toList();
        return new PackagesConfig(diffPackages, githubToken);
    }
}
