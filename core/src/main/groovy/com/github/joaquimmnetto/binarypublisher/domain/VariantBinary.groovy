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

    private static final String UNKNOWN = 'unknown'

    final String os
    final String arch
    final String release
    final String pathTemplate
    final List<VariantRemoteSource> remoteSources
    final PackagingSpec packaging

    /** Test and programmatic use — builds {@code remoteSources} from at most one url/github pair
     * (github wins when both are set, matching legacy single-source YAML). */
    VariantBinary(String os, String arch, String release,
                  String urlTemplate,
                  String pathTemplate = null,
                  String githubReleaseTemplate = null,
                  PackagingSpec packaging = null) {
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

    /**
     * Maven classifier aligned with {@code kr.motd.maven.os.Detector} / os-maven-plugin /
     * com.google.osdetector — {@code os.detected.name}-{@code os.detected.arch}, with an optional
     * {@code release} suffix for variants that are not selected by auto-detection (e.g. musl).
     */
    String classifier() {
        String detectedName = normalizeOs(os)
        String detectedArch = normalizeArch(arch)
        String base = "${detectedName}-${detectedArch}"
        release ? "${base}-${release}" : base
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

    /**
     * Normalizes YAML {@code os} values to {@code os.detected.name}. Mirrors
     * {@code kr.motd.maven.os.Detector#normalizeOs(String)}.
     */
    static String normalizeOs(String value) {
        value = normalizeToken(value)
        if (value.startsWith('aix')) {
            return 'aix'
        }
        if (value.startsWith('hpux')) {
            return 'hpux'
        }
        if (value.startsWith('os400')) {
            if (value.length() <= 5 || !Character.isDigit(value.charAt(5))) {
                return 'os400'
            }
        }
        if (value.startsWith('linux')) {
            return 'linux'
        }
        if (value.startsWith('mac') || value.startsWith('osx')) {
            return 'osx'
        }
        if (value.startsWith('freebsd')) {
            return 'freebsd'
        }
        if (value.startsWith('openbsd')) {
            return 'openbsd'
        }
        if (value.startsWith('netbsd')) {
            return 'netbsd'
        }
        if (value.startsWith('solaris') || value.startsWith('sunos')) {
            return 'sunos'
        }
        if (value.startsWith('windows')) {
            return 'windows'
        }
        if (value.startsWith('zos')) {
            return 'zos'
        }
        return UNKNOWN
    }

    /**
     * Normalizes YAML {@code arch} values to {@code os.detected.arch}. Mirrors
     * {@code kr.motd.maven.os.Detector#normalizeArch(String)} plus common YAML aliases ({@code arm64}).
     */
    static String normalizeArch(String value) {
        value = normalizeToken(value)
        if (value == 'arm64') {
            return 'aarch_64'
        }
        if (value ==~ /^(x8664|amd64|ia32e|em64t|x64)$/) {
            return 'x86_64'
        }
        if (value ==~ /^(x8632|x86|i[3-6]86|ia32|x32)$/) {
            return 'x86_32'
        }
        if (value ==~ /^(ia64w?|itanium64)$/) {
            return 'itanium_64'
        }
        if (value == 'ia64n') {
            return 'itanium_32'
        }
        if (value ==~ /^(sparc|sparc32)$/) {
            return 'sparc_32'
        }
        if (value ==~ /^(sparcv9|sparc64)$/) {
            return 'sparc_64'
        }
        if (value ==~ /^(arm|arm32)$/) {
            return 'arm_32'
        }
        if (value == 'aarch64') {
            return 'aarch_64'
        }
        if (value ==~ /^(mips|mips32)$/) {
            return 'mips_32'
        }
        if (value ==~ /^(mipsel|mips32el)$/) {
            return 'mipsel_32'
        }
        if (value == 'mips64') {
            return 'mips_64'
        }
        if (value == 'mips64el') {
            return 'mipsel_64'
        }
        if (value ==~ /^(ppc|ppc32)$/) {
            return 'ppc_32'
        }
        if (value ==~ /^(ppcle|ppc32le)$/) {
            return 'ppcle_32'
        }
        if (value == 'ppc64') {
            return 'ppc_64'
        }
        if (value == 'ppc64le') {
            return 'ppcle_64'
        }
        if (value == 's390') {
            return 's390_32'
        }
        if (value == 's390x') {
            return 's390_64'
        }
        if (value ==~ /^(riscv|riscv32)$/) {
            return 'riscv'
        }
        if (value == 'riscv64') {
            return 'riscv64'
        }
        if (value == 'e2k') {
            return 'e2k'
        }
        if (value == 'loongarch64') {
            return 'loongarch_64'
        }
        return UNKNOWN
    }

    private static String normalizeToken(String value) {
        if (value == null) {
            return ''
        }
        return value.toLowerCase(Locale.US).replaceAll(/[^a-z0-9]+/, '')
    }
}
