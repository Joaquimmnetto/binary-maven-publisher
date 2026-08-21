package com.github.joaquimmnetto.binarypublisher.domain

/**
 * One (package, version, variant) combination to resolve — the output of expanding a
 * {@link PackagesConfig}, before any binary has been fetched. {@code githubRepo}/
 * {@code githubToken} are only meaningful for a {@link VariantBinary#isGithubRelease} variant —
 * denormalized here from the owning {@link PackageDefinition}/{@link PackagesConfig} the same way
 * {@code group}/{@code artifactId} already are, so {@code FetchVariantBinary} needs nothing beyond
 * the work item itself. {@code packaging} is the already-resolved *effective* {@link PackagingSpec}
 * for this variant — {@code ExpandPackageVariants} picks the variant's own block if it declared
 * one, else the owning package's root-level block, else {@code null}.
 */
class WorkItem {

    final String group
    final String artifactId
    final String version
    final VariantBinary variant
    final String githubRepo
    final String githubToken
    final PackagingSpec packaging

    WorkItem(String group, String artifactId, String version, VariantBinary variant,
             String githubRepo = null, String githubToken = null, PackagingSpec packaging = null) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.variant = variant
        this.githubRepo = githubRepo
        this.githubToken = githubToken
        this.packaging = packaging
    }

//    String getFullName() {
//        return "${group}:${artifactId}:${version}:${variant.classifier()}"
//    }

    PackageDescription getPackageDescription() {
        return new PackageDescription(group, artifactId, version, variant.classifier())
    }
}
