package com.github.joaquimmnetto.binarypublisher.domain;

import java.net.URI;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One OS/arch build of a package, as declared under a package's {@code variant_binaries} list.
 */
public record VariantBinary(
        String os,
        String arch,
        String release,
        String pathTemplate,
        List<VariantRemoteSource> remoteSources,
        PackagingSpec packaging
) {

    private static final String UNKNOWN = "unknown";
    private static final Pattern X86_64 = Pattern.compile("^(x8664|amd64|ia32e|em64t|x64)$");
    private static final Pattern X86_32 = Pattern.compile("^(x8632|x86|i[3-6]86|ia32|x32)$");
    private static final Pattern IA_64 = Pattern.compile("^(ia64w?|itanium64)$");
    private static final Pattern SPARC_32 = Pattern.compile("^(sparc|sparc32)$");
    private static final Pattern SPARC_64 = Pattern.compile("^(sparcv9|sparc64)$");
    private static final Pattern ARM_32 = Pattern.compile("^(arm|arm32)$");
    private static final Pattern MIPS_32 = Pattern.compile("^(mips|mips32)$");
    private static final Pattern MIPSEL_32 = Pattern.compile("^(mipsel|mips32el)$");
    private static final Pattern PPC_32 = Pattern.compile("^(ppc|ppc32)$");
    private static final Pattern PPCLE_32 = Pattern.compile("^(ppcle|ppc32le)$");
    private static final Pattern RISCV_32 = Pattern.compile("^(riscv|riscv32)$");

    public VariantBinary {
        remoteSources = remoteSources == null ? List.of() : List.copyOf(remoteSources);
    }

    public VariantBinary(String os, String arch, String release, String pathTemplate, List<VariantRemoteSource> remoteSources) {
        this(os, arch, release, pathTemplate, remoteSources, null);
    }

    public static VariantBinary fromUrl(String os, String arch, String release, String urlTemplate) {
        return fromUrl(os, arch, release, urlTemplate, null);
    }

    public static VariantBinary fromUrl(String os, String arch, String release, String urlTemplate, PackagingSpec packaging) {
        List<VariantRemoteSource> sources = urlTemplate == null ? List.of() : List.of(VariantRemoteSource.url(urlTemplate));
        return new VariantBinary(os, arch, release, null, sources, packaging);
    }

    public static VariantBinary fromPath(String os, String arch, String release, String pathTemplate) {
        return fromPath(os, arch, release, pathTemplate, null);
    }

    public static VariantBinary fromPath(String os, String arch, String release, String pathTemplate, PackagingSpec packaging) {
        return new VariantBinary(os, arch, release, pathTemplate, List.of(), packaging);
    }

    public static VariantBinary fromGithubRelease(String os, String arch, String release, String githubReleaseTemplate) {
        return fromGithubRelease(os, arch, release, githubReleaseTemplate, null);
    }

    public static VariantBinary fromGithubRelease(String os, String arch, String release, String githubReleaseTemplate, PackagingSpec packaging) {
        List<VariantRemoteSource> sources = githubReleaseTemplate == null
                ? List.of()
                : List.of(VariantRemoteSource.githubRelease(githubReleaseTemplate));
        return new VariantBinary(os, arch, release, null, sources, packaging);
    }

    public static VariantBinary fromSources(String os, String arch, String release, List<VariantRemoteSource> remoteSources) {
        return fromSources(os, arch, release, remoteSources, null);
    }

    public static VariantBinary fromSources(String os, String arch, String release, List<VariantRemoteSource> remoteSources, PackagingSpec packaging) {
        return new VariantBinary(os, arch, release, null, remoteSources, packaging);
    }

    public boolean hasRemoteSource() {
        return !remoteSources.isEmpty();
    }

    public boolean isDownloadable() {
        return remoteSources.stream().anyMatch(s -> s.kind() == VariantRemoteSource.Kind.URL);
    }

    public boolean isLocal() {
        return pathTemplate != null;
    }

    public boolean isGithubRelease() {
        return remoteSources.stream().anyMatch(s -> s.kind() == VariantRemoteSource.Kind.GITHUB_RELEASE);
    }

    /**
     * Maven classifier aligned with {@code kr.motd.maven.os.Detector} / os-maven-plugin /
     * com.google.osdetector.
     */
    public String classifier() {
        String detectedName = normalizeOs(os);
        String detectedArch = normalizeArch(arch);
        String base = detectedName + "-" + detectedArch;
        return release != null && !release.isEmpty() ? base + "-" + release : base;
    }

    public String substitute(String template) {
        String resolved = template.replace("%OS%", os).replace("%ARCH%", arch);
        return release != null && !release.isEmpty() ? resolved.replace("%RELEASE%", release) : resolved;
    }

    public URI resolveUrl(String version, String urlTemplate) {
        return URI.create(substitute(urlTemplate).replace("%VERSION%", version));
    }

    public Path resolvePath(String version) {
        return Paths.get(substitute(pathTemplate).replace("%VERSION%", version));
    }

    public GithubAssetRef resolveGithubAsset(String version, String githubReleaseTemplate) {
        String resolved = substitute(githubReleaseTemplate).replace("%VERSION%", version);
        int slash = resolved.indexOf('/');
        if (slash < 0) {
            throw new IllegalArgumentException(
                    "github_release must be in '<tag>/<asset-name>' form, got: " + resolved);
        }
        return new GithubAssetRef(resolved.substring(0, slash), resolved.substring(slash + 1));
    }

    public static String normalizeOs(String value) {
        value = normalizeToken(value);
        if (value.startsWith("aix")) {
            return "aix";
        }
        if (value.startsWith("hpux")) {
            return "hpux";
        }
        if (value.startsWith("os400")) {
            if (value.length() <= 5 || !Character.isDigit(value.charAt(5))) {
                return "os400";
            }
        }
        if (value.startsWith("linux")) {
            return "linux";
        }
        if (value.startsWith("mac") || value.startsWith("osx")) {
            return "osx";
        }
        if (value.startsWith("freebsd")) {
            return "freebsd";
        }
        if (value.startsWith("openbsd")) {
            return "openbsd";
        }
        if (value.startsWith("netbsd")) {
            return "netbsd";
        }
        if (value.startsWith("solaris") || value.startsWith("sunos")) {
            return "sunos";
        }
        if (value.startsWith("windows")) {
            return "windows";
        }
        if (value.startsWith("zos")) {
            return "zos";
        }
        return UNKNOWN;
    }

    public static String normalizeArch(String value) {
        value = normalizeToken(value);
        if ("arm64".equals(value)) {
            return "aarch_64";
        }
        if (X86_64.matcher(value).matches()) {
            return "x86_64";
        }
        if (X86_32.matcher(value).matches()) {
            return "x86_32";
        }
        if (IA_64.matcher(value).matches()) {
            return "itanium_64";
        }
        if ("ia64n".equals(value)) {
            return "itanium_32";
        }
        if (SPARC_32.matcher(value).matches()) {
            return "sparc_32";
        }
        if (SPARC_64.matcher(value).matches()) {
            return "sparc_64";
        }
        if (ARM_32.matcher(value).matches()) {
            return "arm_32";
        }
        if ("aarch64".equals(value)) {
            return "aarch_64";
        }
        if (MIPS_32.matcher(value).matches()) {
            return "mips_32";
        }
        if (MIPSEL_32.matcher(value).matches()) {
            return "mipsel_32";
        }
        if ("mips64".equals(value)) {
            return "mips_64";
        }
        if ("mips64el".equals(value)) {
            return "mipsel_64";
        }
        if (PPC_32.matcher(value).matches()) {
            return "ppc_32";
        }
        if (PPCLE_32.matcher(value).matches()) {
            return "ppcle_32";
        }
        if ("ppc64".equals(value)) {
            return "ppc_64";
        }
        if ("ppc64le".equals(value)) {
            return "ppcle_64";
        }
        if ("s390".equals(value)) {
            return "s390_32";
        }
        if ("s390x".equals(value)) {
            return "s390_64";
        }
        if (RISCV_32.matcher(value).matches()) {
            return "riscv";
        }
        if ("riscv64".equals(value)) {
            return "riscv64";
        }
        if ("e2k".equals(value)) {
            return "e2k";
        }
        if ("loongarch64".equals(value)) {
            return "loongarch_64";
        }
        return UNKNOWN;
    }

    private static String normalizeToken(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "");
    }
}
