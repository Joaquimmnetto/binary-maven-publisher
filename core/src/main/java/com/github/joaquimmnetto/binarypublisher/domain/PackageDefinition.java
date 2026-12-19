package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.List;

/**
 * One entry under the config's {@code packages:} map — a group:artifact id, the versions to build,
 * and the OS/arch variants each version is built for.
 */
public record PackageDefinition(
        String group,
        String artifactId,
        List<String> versions,
        List<VariantBinary> variants,
        String githubRepo,
        boolean versionsFromGithub,
        VersionConstraint versionConstraint,
        PackagingSpec packaging,
        boolean universalVariant
) {

    public PackageDefinition {
        versions = versions == null ? List.of() : List.copyOf(versions);
        variants = variants == null ? List.of() : List.copyOf(variants);
    }

    public PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants) {
        this(group, artifactId, versions, variants, null, false, null, null, true);
    }

    public PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants,
                             String githubRepo) {
        this(group, artifactId, versions, variants, githubRepo, false, null, null, true);
    }

    public PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants,
                             String githubRepo, boolean versionsFromGithub) {
        this(group, artifactId, versions, variants, githubRepo, versionsFromGithub, null, null, true);
    }

    public PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants,
                             String githubRepo, boolean versionsFromGithub, VersionConstraint versionConstraint) {
        this(group, artifactId, versions, variants, githubRepo, versionsFromGithub, versionConstraint, null, true);
    }

    public PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants,
                             String githubRepo, boolean versionsFromGithub, VersionConstraint versionConstraint,
                             PackagingSpec packaging) {
        this(group, artifactId, versions, variants, githubRepo, versionsFromGithub, versionConstraint, packaging, true);
    }

    public PackageDefinition withVersions(List<String> newVersions) {
        return new PackageDefinition(group, artifactId, newVersions, variants, githubRepo, versionsFromGithub,
                versionConstraint, packaging, universalVariant);
    }
}
