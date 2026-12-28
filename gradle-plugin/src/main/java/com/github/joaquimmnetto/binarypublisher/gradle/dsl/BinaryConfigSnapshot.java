package com.github.joaquimmnetto.binarypublisher.gradle.dsl;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition;
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig;
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec;
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary;
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource;
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint;

import java.io.Serial;
import java.io.Serializable;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable, {@link Serializable} configuration snapshots captured lazily as Configuration Cache
 * safe Gradle task inputs. External nullable values are stored in private nullable fields and
 * exposed internally via {@link Optional}.
 */
public final class BinaryConfigSnapshot {

    private BinaryConfigSnapshot() {
    }

    public static List<PackageSnapshot> fromExtension(BinaryPublisherExtension extension, Path projectDir) {
        Objects.requireNonNull(extension, "extension cannot be null");
        var baseDir = Objects.requireNonNull(projectDir, "projectDir cannot be null")
                .toAbsolutePath().normalize();

        var snapshots = new ArrayList<PackageSnapshot>();
        var seenCoordinates = new HashSet<String>();

        for (var pkg : extension.getPackages()) {
            var snapshot = snapshotPackage(pkg, baseDir);
            var coordinate = snapshot.group() + ":" + snapshot.artifactId();
            if (!seenCoordinates.add(coordinate)) {
                throw new IllegalArgumentException(
                        "Duplicate binaryPublisher package coordinate: " + coordinate);
            }
            snapshots.add(snapshot);
        }
        return immutableList(snapshots);
    }

    public static PackagesConfig toPackagesConfig(List<PackageSnapshot> snapshots, Optional<String> githubToken) {
        Objects.requireNonNull(snapshots, "snapshots cannot be null");
        Objects.requireNonNull(githubToken, "githubToken cannot be null");

        var definitions = new ArrayList<PackageDefinition>(snapshots.size());
        for (var pkg : snapshots) {
            var variants = new ArrayList<VariantBinary>(pkg.variants().size());
            for (var variant : pkg.variants()) {
                var remoteSources = new ArrayList<VariantRemoteSource>(variant.remoteSources().size());
                for (var source : variant.remoteSources()) {
                    remoteSources.add(new VariantRemoteSource(source.kind(), source.template()));
                }
                var variantPackaging = variant.packaging().map(BinaryConfigSnapshot::toPackagingSpec).orElse(null);
                variants.add(new VariantBinary(
                        variant.os(),
                        variant.arch(),
                        variant.release().orElse(null),
                        variant.pathTemplate().orElse(null),
                        remoteSources,
                        variantPackaging));
            }
            var constraint = pkg.versionConstraint().map(VersionConstraint::parse).orElse(null);
            var pkgPackaging = pkg.packaging().map(BinaryConfigSnapshot::toPackagingSpec).orElse(null);
            definitions.add(new PackageDefinition(
                    pkg.group(),
                    pkg.artifactId(),
                    pkg.versions(),
                    variants,
                    pkg.githubRepo().orElse(null),
                    pkg.versionsFromGithub(),
                    constraint,
                    pkgPackaging,
                    pkg.universalVariant()));
        }
        var token = githubToken.filter(v -> !v.isBlank()).orElse(null);
        return new PackagesConfig(definitions, token);
    }

    private static PackagingSpec toPackagingSpec(PackagingSnapshot snapshot) {
        return new PackagingSpec(
                snapshot.singleBinaryPattern().orElse(null),
                snapshot.ignoreBaseDir(),
                snapshot.includePatterns(),
                snapshot.excludePatterns());
    }

    private static PackageSnapshot snapshotPackage(BinaryPackageSpec pkg, Path baseDir) {
        var name = pkg.getName();
        var group = trimToOptional(pkg.getGroup().getOrNull())
                .orElseThrow(() -> new IllegalArgumentException(
                        "binaryPublisher package '" + name + "' must declare a non-blank group (or set project.group)"));
        var artifactId = trimToOptional(pkg.getArtifactId().getOrNull())
                .orElseThrow(() -> new IllegalArgumentException(
                        "binaryPublisher package '" + name + "' must declare a non-blank artifactId"));
        var label = group + ":" + artifactId;

        var versionsFromGithub = Boolean.TRUE.equals(pkg.getVersionsFromGithub().getOrNull());
        var rawVersions = pkg.getVersions().getOrElse(List.of());
        var versions = new ArrayList<String>(rawVersions.size());
        for (var version : rawVersions) {
            if (version == null || version.isBlank()) {
                throw new IllegalArgumentException(
                        "binaryPublisher package '" + label + "' contains a blank version entry");
            }
            versions.add(version.trim());
        }
        if (!versionsFromGithub && versions.isEmpty()) {
            throw new IllegalArgumentException(
                    "binaryPublisher package '" + label + "' must declare versions or set versionsFromGithub = true");
        }

        var githubRepo = trimToOptional(pkg.getGithubRepo().getOrNull()).orElse(null);
        var versionConstraint = trimToOptional(pkg.getVersionConstraint().getOrNull()).orElse(null);
        if (versionConstraint != null) {
            VersionConstraint.parse(versionConstraint);
        }

        var pkgPackaging = pkg.isPackagingConfigured()
                ? snapshotPackaging(pkg.getPackaging(), "package '" + label + "'")
                : null;

        var rawVariants = pkg.getVariants();
        if (rawVariants.isEmpty()) {
            throw new IllegalArgumentException(
                    "binaryPublisher package '" + label + "' must declare at least one variant");
        }

        var variants = new ArrayList<VariantSnapshot>(rawVariants.size());
        var hasGithubReleaseVariant = false;
        for (int i = 0; i < rawVariants.size(); i++) {
            var variant = snapshotVariant(rawVariants.get(i), label + " variant[" + i + "]", baseDir);
            for (var source : variant.remoteSources()) {
                if (source.kind() == VariantRemoteSource.Kind.GITHUB_RELEASE) {
                    hasGithubReleaseVariant = true;
                }
            }
            variants.add(variant);
        }

        var needsGithubForVersions = versionsFromGithub && versions.isEmpty();
        if ((needsGithubForVersions || hasGithubReleaseVariant) && githubRepo == null) {
            throw new IllegalArgumentException(
                    "binaryPublisher package '" + label
                            + "' must declare githubRepo when versionsFromGithub or githubRelease is used");
        }

        var universalVariant = !Boolean.FALSE.equals(pkg.getUniversalVariant().getOrNull());
        return new PackageSnapshot(group, artifactId, versions, variants, githubRepo, versionsFromGithub,
                versionConstraint, pkgPackaging, universalVariant);
    }

    private static VariantSnapshot snapshotVariant(BinaryVariantSpec variant, String label, Path baseDir) {
        var os = trimToOptional(variant.getOs().getOrNull())
                .orElseThrow(() -> new IllegalArgumentException(
                        "binaryPublisher " + label + " must declare a non-blank os"));
        var arch = trimToOptional(variant.getArch().getOrNull())
                .orElseThrow(() -> new IllegalArgumentException(
                        "binaryPublisher " + label + " must declare a non-blank arch"));
        var release = trimToOptional(variant.getRelease().getOrNull()).orElse(null);

        String pathTemplate = null;
        if (variant.getPath().isPresent()) {
            var rawPath = variant.getPath().get();
            if (rawPath == null || rawPath.isBlank()) {
                throw new IllegalArgumentException("binaryPublisher " + label + " path cannot be blank");
            }
            pathTemplate = resolvePathTemplate(rawPath, baseDir);
        }

        var remoteSources = new ArrayList<RemoteSourceSnapshot>(variant.getRemoteSources().size());
        for (var entry : variant.getRemoteSources()) {
            if (entry.template == null || entry.template.isBlank()) {
                throw new IllegalArgumentException(
                        "binaryPublisher " + label + " " + entry.kind + " template cannot be blank");
            }
            remoteSources.add(new RemoteSourceSnapshot(entry.kind, entry.template));
        }

        var hasPath = pathTemplate != null;
        var hasRemote = !remoteSources.isEmpty();
        if (hasPath == hasRemote) {
            throw new IllegalArgumentException(
                    "binaryPublisher " + label + " must declare either path or remote source(s), not both or neither");
        }

        var packaging = variant.isPackagingConfigured()
                ? snapshotPackaging(variant.getPackaging(), label)
                : null;

        return new VariantSnapshot(os, arch, release, pathTemplate, remoteSources, packaging);
    }

    private static String resolvePathTemplate(String rawPath, Path baseDir) {
        var candidate = Paths.get(rawPath);
        var resolved = candidate.isAbsolute() ? candidate.normalize() : baseDir.resolve(candidate).normalize();
        return resolved.toAbsolutePath().normalize().toString();
    }

    private static PackagingSnapshot snapshotPackaging(BinaryPackagingSpec spec, String label) {
        var singlePattern = blankToOptional(spec.getSingleBinaryPattern().getOrNull()).orElse(null);
        var ignoreBaseDir = Boolean.TRUE.equals(spec.getIgnoreBaseDir().getOrNull());
        var includePatterns = immutableList(spec.getIncludePatterns().getOrElse(List.of()));
        var excludePatterns = immutableList(spec.getExcludePatterns().getOrElse(List.of()));

        if (singlePattern != null && (!includePatterns.isEmpty() || !excludePatterns.isEmpty())) {
            throw new IllegalArgumentException(
                    "binaryPublisher " + label
                            + " packaging declares both singleBinaryPattern and includePatterns/excludePatterns"
                            + " — these are mutually exclusive");
        }
        return new PackagingSnapshot(singlePattern, ignoreBaseDir, includePatterns, excludePatterns);
    }

    private static <T> List<T> immutableList(List<T> items) {
        return Collections.unmodifiableList(new ArrayList<>(items));
    }

    private static Optional<String> trimToOptional(String value) {
        return Optional.ofNullable(value).map(String::trim).filter(s -> !s.isEmpty());
    }

    private static Optional<String> blankToOptional(String value) {
        return Optional.ofNullable(value).filter(s -> !s.isBlank());
    }

    public static final class PackagingSnapshot implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private final String singleBinaryPattern;
        private final boolean ignoreBaseDir;
        private final List<String> includePatterns;
        private final List<String> excludePatterns;

        public PackagingSnapshot(String singleBinaryPattern, boolean ignoreBaseDir,
                                 List<String> includePatterns, List<String> excludePatterns) {
            this.singleBinaryPattern = singleBinaryPattern;
            this.ignoreBaseDir = ignoreBaseDir;
            this.includePatterns = immutableList(includePatterns);
            this.excludePatterns = immutableList(excludePatterns);
        }

        public Optional<String> singleBinaryPattern() {
            return Optional.ofNullable(singleBinaryPattern);
        }

        public boolean ignoreBaseDir() {
            return ignoreBaseDir;
        }

        public List<String> includePatterns() {
            return includePatterns;
        }

        public List<String> excludePatterns() {
            return excludePatterns;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PackagingSnapshot that)) return false;
            return ignoreBaseDir == that.ignoreBaseDir
                    && Objects.equals(singleBinaryPattern, that.singleBinaryPattern)
                    && Objects.equals(includePatterns, that.includePatterns)
                    && Objects.equals(excludePatterns, that.excludePatterns);
        }

        @Override
        public int hashCode() {
            return Objects.hash(singleBinaryPattern, ignoreBaseDir, includePatterns, excludePatterns);
        }

        @Override
        public String toString() {
            return "PackagingSnapshot[singleBinaryPattern=" + singleBinaryPattern
                    + ", ignoreBaseDir=" + ignoreBaseDir
                    + ", includePatterns=" + includePatterns
                    + ", excludePatterns=" + excludePatterns + "]";
        }
    }

    public static final class RemoteSourceSnapshot implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private final VariantRemoteSource.Kind kind;
        private final String template;

        public RemoteSourceSnapshot(VariantRemoteSource.Kind kind, String template) {
            this.kind = Objects.requireNonNull(kind, "kind cannot be null");
            this.template = Objects.requireNonNull(template, "template cannot be null");
        }

        public VariantRemoteSource.Kind kind() {
            return kind;
        }

        public String template() {
            return template;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof RemoteSourceSnapshot that)) return false;
            return kind == that.kind && Objects.equals(template, that.template);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, template);
        }

        @Override
        public String toString() {
            return "RemoteSourceSnapshot[kind=" + kind + ", template=" + template + "]";
        }
    }

    public static final class VariantSnapshot implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private final String os;
        private final String arch;
        private final String release;
        private final String pathTemplate;
        private final List<RemoteSourceSnapshot> remoteSources;
        private final PackagingSnapshot packaging;

        public VariantSnapshot(String os, String arch, String release, String pathTemplate,
                               List<RemoteSourceSnapshot> remoteSources, PackagingSnapshot packaging) {
            this.os = Objects.requireNonNull(os, "os cannot be null");
            this.arch = Objects.requireNonNull(arch, "arch cannot be null");
            this.release = release;
            this.pathTemplate = pathTemplate;
            this.remoteSources = immutableList(remoteSources);
            this.packaging = packaging;
        }

        public String os() {
            return os;
        }

        public String arch() {
            return arch;
        }

        public Optional<String> release() {
            return Optional.ofNullable(release);
        }

        public Optional<String> pathTemplate() {
            return Optional.ofNullable(pathTemplate);
        }

        public List<RemoteSourceSnapshot> remoteSources() {
            return remoteSources;
        }

        public Optional<PackagingSnapshot> packaging() {
            return Optional.ofNullable(packaging);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof VariantSnapshot that)) return false;
            return Objects.equals(os, that.os)
                    && Objects.equals(arch, that.arch)
                    && Objects.equals(release, that.release)
                    && Objects.equals(pathTemplate, that.pathTemplate)
                    && Objects.equals(remoteSources, that.remoteSources)
                    && Objects.equals(packaging, that.packaging);
        }

        @Override
        public int hashCode() {
            return Objects.hash(os, arch, release, pathTemplate, remoteSources, packaging);
        }

        @Override
        public String toString() {
            return "VariantSnapshot[os=" + os + ", arch=" + arch + ", release=" + release
                    + ", pathTemplate=" + pathTemplate + ", remoteSources=" + remoteSources
                    + ", packaging=" + packaging + "]";
        }
    }

    public static final class PackageSnapshot implements Serializable {
        @Serial
        private static final long serialVersionUID = 1L;

        private final String group;
        private final String artifactId;
        private final List<String> versions;
        private final List<VariantSnapshot> variants;
        private final String githubRepo;
        private final boolean versionsFromGithub;
        private final String versionConstraint;
        private final PackagingSnapshot packaging;
        private final boolean universalVariant;

        public PackageSnapshot(String group, String artifactId, List<String> versions,
                               List<VariantSnapshot> variants, String githubRepo, boolean versionsFromGithub,
                               String versionConstraint, PackagingSnapshot packaging, boolean universalVariant) {
            this.group = Objects.requireNonNull(group, "group cannot be null");
            this.artifactId = Objects.requireNonNull(artifactId, "artifactId cannot be null");
            this.versions = immutableList(versions);
            this.variants = immutableList(variants);
            this.githubRepo = githubRepo;
            this.versionsFromGithub = versionsFromGithub;
            this.versionConstraint = versionConstraint;
            this.packaging = packaging;
            this.universalVariant = universalVariant;
        }

        public String group() {
            return group;
        }

        public String artifactId() {
            return artifactId;
        }

        public List<String> versions() {
            return versions;
        }

        public List<VariantSnapshot> variants() {
            return variants;
        }

        public Optional<String> githubRepo() {
            return Optional.ofNullable(githubRepo);
        }

        public boolean versionsFromGithub() {
            return versionsFromGithub;
        }

        public Optional<String> versionConstraint() {
            return Optional.ofNullable(versionConstraint);
        }

        public Optional<PackagingSnapshot> packaging() {
            return Optional.ofNullable(packaging);
        }

        public boolean universalVariant() {
            return universalVariant;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof PackageSnapshot that)) return false;
            return versionsFromGithub == that.versionsFromGithub
                    && universalVariant == that.universalVariant
                    && Objects.equals(group, that.group)
                    && Objects.equals(artifactId, that.artifactId)
                    && Objects.equals(versions, that.versions)
                    && Objects.equals(variants, that.variants)
                    && Objects.equals(githubRepo, that.githubRepo)
                    && Objects.equals(versionConstraint, that.versionConstraint)
                    && Objects.equals(packaging, that.packaging);
        }

        @Override
        public int hashCode() {
            return Objects.hash(group, artifactId, versions, variants, githubRepo,
                    versionsFromGithub, versionConstraint, packaging, universalVariant);
        }

        @Override
        public String toString() {
            return "PackageSnapshot[group=" + group + ", artifactId=" + artifactId
                    + ", versions=" + versions + ", variants=" + variants
                    + ", githubRepo=" + githubRepo + ", versionsFromGithub=" + versionsFromGithub
                    + ", versionConstraint=" + versionConstraint + ", packaging=" + packaging
                    + ", universalVariant=" + universalVariant + "]";
        }
    }
}
