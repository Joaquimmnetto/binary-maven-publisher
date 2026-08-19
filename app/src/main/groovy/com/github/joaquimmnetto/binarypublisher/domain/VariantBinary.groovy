package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

import java.nio.file.Path
import java.nio.file.Paths

/**
 * One OS/arch build of a package, as declared under a package's `variant_binaries` list. Its
 * binary comes from a local {@code path} (used as-is), or from one or more remote sources —
 * {@code url} and/or {@code github_release} entries, tried in declaration order when several are
 * declared (see {@link VariantRemoteSource} and {@code FetchVariantBinary}). {@code packaging}
 * (nullable) is this variant's own {@code packaging:} block — see {@link PackagingSpec}.
 */
@EqualsAndHashCode
class VariantBinary {

    final String os
    final String arch
    final String release
    final String pathTemplate
    final List<VariantRemoteSource> remoteSources
    final PackagingSpec packaging

    /** Test and programmatic use — builds {@code remoteSources} from at most one url/github pair
     * (github wins when both are set, matching legacy single-source YAML). */
    VariantBinary(String os, String arch, String release, String urlTemplate, String pathTemplate = null,
                  String githubReleaseTemplate = null, PackagingSpec packaging = null) {
        this(os, arch, release, pathTemplate, legacyRemoteSources(urlTemplate, githubReleaseTemplate), packaging)
    }

    VariantBinary(String os, String arch, String release, String pathTemplate,
                  List<VariantRemoteSource> remoteSources, PackagingSpec packaging = null) {
        this.os = os
        this.arch = arch
        this.release = release
        this.pathTemplate = pathTemplate
        this.remoteSources = remoteSources ?: []
        this.packaging = packaging
    }

    private static List<VariantRemoteSource> legacyRemoteSources(String urlTemplate, String githubReleaseTemplate) {
        if (githubReleaseTemplate) {
            return [VariantRemoteSource.githubRelease(githubReleaseTemplate)]
        }
        if (urlTemplate) {
            return [VariantRemoteSource.url(urlTemplate)]
        }
        return []
    }

    boolean hasRemoteSource() {
        !remoteSources.isEmpty()
    }

    boolean isDownloadable() {
        remoteSources.any { it.kind == VariantRemoteSource.Kind.URL }
    }

    boolean isLocal() {
        pathTemplate != null
    }

    boolean isGithubRelease() {
        remoteSources.any { it.kind == VariantRemoteSource.Kind.GITHUB_RELEASE }
    }

    String classifier() {
        release ? "${os}-${arch}-${release}" : "${os}-${arch}"
    }

    /** Substitutes this variant's own placeholders (%OS%, %ARCH%, %RELEASE%) into a template. */
    String substitute(String template) {
        def resolved = template.replace("%OS%", os).replace("%ARCH%", arch)
        release ? resolved.replace("%RELEASE%", release) : resolved
    }

    URI resolveUrl(String version, String urlTemplate) {
        URI.create(substitute(urlTemplate).replace("%VERSION%", version))
    }

    Path resolvePath(String version) {
        Paths.get(substitute(pathTemplate).replace("%VERSION%", version))
    }

    /**
     * Resolves a {@code github_release} template (a {@code <tag>/<asset-name>} path) into a concrete
     * tag and asset name, after substituting %OS%/%ARCH%/%RELEASE%/%VERSION%.
     */
    GithubAssetRef resolveGithubAsset(String version, String githubReleaseTemplate) {
        String resolved = substitute(githubReleaseTemplate).replace("%VERSION%", version)
        int slash = resolved.indexOf('/')
        if (slash < 0) {
            throw new IllegalArgumentException(
                    "github_release must be in '<tag>/<asset-name>' form, got: ${resolved}")
        }
        new GithubAssetRef(resolved.substring(0, slash), resolved.substring(slash + 1))
    }
}
