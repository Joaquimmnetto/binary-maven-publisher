package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

/**
 * One entry under the config's `packages:` map — a group:artifact id, the versions to publish,
 * and the OS/arch variants each version is built for. `githubRepo` (`owner/repo`) and
 * `versionsFromGithub` are independent of each other: a package can declare a github repo for its
 * variants' {@code github_release} binaries while still listing its versions explicitly, exactly
 * like a non-github package — {@code versionsFromGithub} only matters to
 * {@code ResolveGithubVersions}, which leaves an already-populated {@code versions} list alone.
 */
@EqualsAndHashCode
class PackageDefinition {

    final String group
    final String artifactId
    final List<String> versions
    final List<VariantBinary> variants
    final String githubRepo
    final boolean versionsFromGithub

    PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants,
                       String githubRepo = null, boolean versionsFromGithub = false) {
        this.group = group
        this.artifactId = artifactId
        this.versions = versions
        this.variants = variants
        this.githubRepo = githubRepo
        this.versionsFromGithub = versionsFromGithub
    }

    /** An otherwise-identical copy with its versions replaced — e.g. after GitHub discovery. */
    PackageDefinition withVersions(List<String> newVersions) {
        new PackageDefinition(group, artifactId, newVersions, variants, githubRepo, versionsFromGithub)
    }
}
