package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger
import org.semver4j.Semver

/**
 * Narrows a package's versions to the range declared by its {@code versionConstraint} (see
 * {@link VersionConstraint}), e.g. {@code [4,latest[} — parsed from {@code versions: { from_github:
 * true, constraint: '...' } } (see {@link PackageDefinition}), so it only ever applies to a
 * {@code from_github} package. Runs after {@link ResolveGithubVersions} — so a {@code from_github}
 * package's versions are already resolved to real strings — and before {@link ExpandPackageVariants},
 * which only ever expands whatever final versions list it's handed. A package with no
 * {@code versionConstraint} passes through completely unchanged.
 *
 * versionConstraint assumes semver, but leniently: both a package's real versions and the
 * constraint's own bound strings (e.g. the bare {@code 4} in {@code [4,latest[}) are parsed with
 * {@link Semver#coerce(String)}, which pads a missing minor/patch with zero ({@code 4} becomes
 * {@code 4.0.0}, {@code 4.13} becomes {@code 4.13.0}) rather than requiring a full
 * {@code major.minor.patch}. If a version or bound doesn't coerce to a version at all (e.g. it has
 * no leading digit), that's an authoring mistake this stage can't safely narrow around — the whole
 * package is dropped (logged, and turned into a {@link PackageConversionException}) rather than
 * guessing which versions to keep, mirroring how the rest of the pipeline skips a single bad entry
 * instead of failing the whole run.
 */
class FilterPackageVersions {

    static class Result {
        final PackagesConfig config
        final List<PackageConversionException> errors

        Result(PackagesConfig config, List<PackageConversionException> errors) {
            this.config = config
            this.errors = errors
        }
    }

    Result filter(PackagesConfig config) {
        List<PackageConversionException> errors = []
        List<PackageDefinition> filtered = config.packages.findResults { filterPackage(it, errors) }
        new Result(new PackagesConfig(filtered, config.githubToken), errors)
    }

    private static PackageDefinition filterPackage(PackageDefinition pkg, List<PackageConversionException> errors) {
        VersionConstraint constraint = pkg.versionConstraint
        if (!constraint) {
            return pkg
        }
        TaggedLogger logger = Logger.withTag("${pkg.group}:${pkg.artifactId}")

        Semver lowerBound = Semver.coerce(constraint.lowerBound)
        Semver upperBound = constraint.upperLatest ? null : Semver.coerce(constraint.upperBound)
        if (!lowerBound || (!constraint.upperLatest && !upperBound)) {
            return fail(pkg, errors, logger,
                    "versionConstraint '${constraint.raw}' has a bound that is not a valid version")
        }

        Map<String, Semver> parsedVersions = [:]
        for (String version : pkg.versions) {
            Semver semVer = Semver.coerce(version)
            if (!semVer) {
                return fail(pkg, errors, logger,
                        "versionConstraint '${constraint.raw}' declared, but version '${version}' is not a valid version")
            }
            parsedVersions[version] = semVer
        }
        if (parsedVersions.isEmpty()) {
            return pkg
        }

        Semver upper = constraint.upperLatest ? parsedVersions.values().max() : upperBound
        List<String> matching = pkg.versions.findAll { version ->
            withinRange(parsedVersions[version], lowerBound, constraint.lowerInclusive, upper, constraint.upperInclusive)
        }
        logger.info "-> versionConstraint '${constraint.raw}' narrowed versions ${pkg.versions} to ${matching}"
        pkg.withVersions(matching)
    }

    private static boolean withinRange(Semver version, Semver lower, boolean lowerInclusive,
                                        Semver upper, boolean upperInclusive) {
        boolean aboveLower = lowerInclusive ? version >= lower : version > lower
        boolean belowUpper = upperInclusive ? version <= upper : version < upper
        aboveLower && belowUpper
    }

    private static PackageDefinition fail(PackageDefinition pkg, List<PackageConversionException> errors,
                                           TaggedLogger logger, String message) {
        logger.error "-> Skipping package: ${message}"
        errors << new PackageConversionException("${pkg.group}:${pkg.artifactId}", message)
        return null
    }
}
