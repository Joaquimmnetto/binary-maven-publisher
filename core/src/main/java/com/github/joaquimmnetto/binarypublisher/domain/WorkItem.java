package com.github.joaquimmnetto.binarypublisher.domain;

/**
 * One (package, version, variant) combination to resolve — the output of expanding a
 * {@link PackagesConfig}, before any binary has been fetched.
 */
public record WorkItem(
        String group,
        String artifactId,
        String version,
        VariantBinary variant,
        String githubRepo,
        String githubToken,
        PackagingSpec packaging
) {

    public WorkItem(String group, String artifactId, String version, VariantBinary variant) {
        this(group, artifactId, version, variant, null, null, null);
    }

    public WorkItem(String group, String artifactId, String version, VariantBinary variant, String githubRepo) {
        this(group, artifactId, version, variant, githubRepo, null, null);
    }

    public WorkItem(String group, String artifactId, String version, VariantBinary variant,
                    String githubRepo, String githubToken) {
        this(group, artifactId, version, variant, githubRepo, githubToken, null);
    }

    public PackageDescription getPackageDescription() {
        return packageDescription();
    }

    public PackageDescription packageDescription() {
        return new PackageDescription(group, artifactId, version, variant.classifier());
    }
}
