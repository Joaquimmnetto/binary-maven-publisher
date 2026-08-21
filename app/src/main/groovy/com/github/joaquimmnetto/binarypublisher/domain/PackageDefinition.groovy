package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

/**
 * One entry under the config's `packages:` map — a group:artifact id, the versions to publish,
 * and the OS/arch variants each version is built for. `githubRepo` (`owner/repo`) and
 * `versionsFromGithub` are independent of each other: a package can declare a github repo for its
 * variants' {@code github_release} binaries while still listing its versions explicitly, exactly
 * like a non-github package — {@code versionsFromGithub} only matters to
 * {@code ResolveGithubVersions}, which leaves an already-populated {@code versions} list alone.
 * {@code versionConstraint} (nullable) narrows the versions {@code ResolveGithubVersions}
 * discovers to a range — see {@code FilterPackageVersions} — and, per the YAML shape
 * ({@code versions: { from_github: true, constraint: '...' }}), only ever accompanies
 * {@code versionsFromGithub}; it's parsed from the same {@code versions:} map node, not a
 * separate top-level key. {@code packaging} (nullable) is this package's root-level
 * {@code packaging:} block — see {@link PackagingSpec} — applied by {@code ExpandPackageVariants}
 * to any variant that doesn't declare its own. {@code universalVariant} (defaults to {@code true})
 * controls whether an additional, additive {@code universal} classifier — bundling every plain
 * {@code <os>-<arch>} binary declared for this package — is published alongside the per-variant
 * classifiers; see {@code PackagesPipeline}.
 */
@EqualsAndHashCode
class PackageDefinition {

    final String group
    final String artifactId
    final List<String> versions
    final List<VariantBinary> variants
    final String githubRepo
    final boolean versionsFromGithub
    final VersionConstraint versionConstraint
    final PackagingSpec packaging
    final boolean universalVariant

    PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants,
                       String githubRepo = null, boolean versionsFromGithub = false,
                       VersionConstraint versionConstraint = null, PackagingSpec packaging = null,
                       boolean universalVariant = true) {
        this.group = group
        this.artifactId = artifactId
        this.versions = versions
        this.variants = variants
        this.githubRepo = githubRepo
        this.versionsFromGithub = versionsFromGithub
        this.versionConstraint = versionConstraint
        this.packaging = packaging
        this.universalVariant = universalVariant
    }

    /** An otherwise-identical copy with its versions replaced — e.g. after GitHub discovery, or
     * after narrowing by {@code versionConstraint}. */
    PackageDefinition withVersions(List<String> newVersions) {
        new PackageDefinition(group, artifactId, newVersions, variants, githubRepo, versionsFromGithub,
                versionConstraint, packaging, universalVariant)
    }
}
