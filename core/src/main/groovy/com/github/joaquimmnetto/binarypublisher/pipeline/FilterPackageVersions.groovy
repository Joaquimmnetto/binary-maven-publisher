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
 * {@link VersionConstraint}), e.g. {@code [4,latest[}. Runs after {@link ResolveGithubVersions}
 * and before {@link ExpandPackageVariants}.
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

    private final Logger logger

    FilterPackageVersions(Logger logger = null) {
        this.logger = logger ?: new Logger()
    }

    Result filter(PackagesConfig config) {
        List<PackageConversionException> errors = []
        List<PackageDefinition> filtered = config.packages.findResults { filterPackage(it, errors) }
        new Result(new PackagesConfig(filtered, config.githubToken), errors)
    }

    private PackageDefinition filterPackage(PackageDefinition pkg, List<PackageConversionException> errors) {
        VersionConstraint constraint = pkg.versionConstraint
        if (!constraint) {
            return pkg
        }
        TaggedLogger log = logger.withTag("${pkg.group}:${pkg.artifactId}")

        Semver lowerBound = Semver.coerce(constraint.lowerBound)
        Semver upperBound = constraint.upperLatest ? null : Semver.coerce(constraint.upperBound)
        if (!lowerBound || (!constraint.upperLatest && !upperBound)) {
            return fail(pkg, errors, log,
                    "versionConstraint '${constraint.raw}' has a bound that is not a valid version")
        }

        Map<String, Semver> parsedVersions = [:]
        for (String version : pkg.versions) {
            Semver semVer = Semver.coerce(version)
            if (!semVer) {
                return fail(pkg, errors, log,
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
        log.info "versionConstraint '${constraint.raw}' narrowed versions ${pkg.versions} to ${matching}"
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
        logger.error "Skipping package: ${message}"
        errors << new PackageConversionException("${pkg.group}:${pkg.artifactId}", message)
        return null
    }
}
