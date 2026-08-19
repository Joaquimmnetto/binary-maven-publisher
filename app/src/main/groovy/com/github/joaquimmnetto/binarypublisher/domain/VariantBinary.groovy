package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

import java.nio.file.Path
import java.nio.file.Paths

/**
 * One OS/arch build of a package, as declared under a package's `variant_binaries` list. Its
 * binary comes from a remote {@code url} (downloaded), a local {@code path} (used as-is), or a
 * {@code github_release} (downloaded from a GitHub release asset) — mutually intended
 * alternatives. {@code packaging} (nullable) is this variant's own {@code packaging:} block — see
 * {@link PackagingSpec} — which, if declared at all, is used in its entirety for this variant
 * instead of the owning package's root-level block (see {@code ExpandPackageVariants}).
 */
@EqualsAndHashCode
class VariantBinary {

    final String os
    final String arch
    final String release
    final String urlTemplate
    final String pathTemplate
    final String githubReleaseTemplate
    final PackagingSpec packaging

    VariantBinary(String os, String arch, String release, String urlTemplate, String pathTemplate = null,
                  String githubReleaseTemplate = null, PackagingSpec packaging = null) {
        this.os = os
        this.arch = arch
        this.release = release
        this.urlTemplate = urlTemplate
        this.pathTemplate = pathTemplate
        this.githubReleaseTemplate = githubReleaseTemplate
        this.packaging = packaging
    }

    boolean isDownloadable() {
        urlTemplate != null
    }

    boolean isLocal() {
        pathTemplate != null
    }

    boolean isGithubRelease() {
        githubReleaseTemplate != null
    }

    String classifier() {
        release ? "${os}-${arch}-${release}" : "${os}-${arch}"
    }

    /** Substitutes this variant's own placeholders (%OS%, %ARCH%, %RELEASE%) into a template. */
    String substitute(String template) {
        def resolved = template.replace("%OS%", os).replace("%ARCH%", arch)
        release ? resolved.replace("%RELEASE%", release) : resolved
    }

    URI resolveUrl(String version) {
        URI.create(substitute(urlTemplate).replace("%VERSION%", version))
    }

    Path resolvePath(String version) {
        Paths.get(substitute(pathTemplate).replace("%VERSION%", version))
    }

    /**
     * Resolves {@code githubReleaseTemplate} (a {@code <tag>/<asset-name>} path, e.g.
     * {@code v%VERSION%/examplecli-x86_64-unknown-linux-musl}) into a concrete tag and asset name, after
     * substituting %OS%/%ARCH%/%RELEASE%/%VERSION%.
     */
    GithubAssetRef resolveGithubAsset(String version) {
        String resolved = substitute(githubReleaseTemplate).replace("%VERSION%", version)
        int slash = resolved.indexOf('/')
        if (slash < 0) {
            throw new IllegalArgumentException(
                    "github_release must be in '<tag>/<asset-name>' form, got: ${resolved}")
        }
        new GithubAssetRef(resolved.substring(0, slash), resolved.substring(slash + 1))
    }
}
