package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition;
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig;
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint;
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;
import org.semver4j.Semver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Narrows a package's versions to the range declared by its {@link VersionConstraint}.
 */
public class FilterPackageVersions {

    public record Result(PackagesConfig config, List<PackageConversionException> errors) {
    }

    private final Logger logger;

    public FilterPackageVersions() {
        this(null);
    }

    public FilterPackageVersions(Logger logger) {
        this.logger = logger != null ? logger : new Logger();
    }

    public Result filter(PackagesConfig config) {
        List<PackageConversionException> errors = new ArrayList<>();
        List<PackageDefinition> filtered = new ArrayList<>();
        for (PackageDefinition pkg : config.packages()) {
            PackageDefinition kept = filterPackage(pkg, errors);
            if (kept != null) {
                filtered.add(kept);
            }
        }
        return new Result(new PackagesConfig(filtered, config.githubToken()), errors);
    }

    private PackageDefinition filterPackage(PackageDefinition pkg, List<PackageConversionException> errors) {
        VersionConstraint constraint = pkg.versionConstraint();
        if (constraint == null) {
            return pkg;
        }
        TaggedLogger log = logger.withTag(pkg.group() + ":" + pkg.artifactId());

        Semver lowerBound = Semver.coerce(constraint.lowerBound());
        Semver upperBound = constraint.isUpperLatest() ? null : Semver.coerce(constraint.upperBound());
        if (lowerBound == null || (!constraint.isUpperLatest() && upperBound == null)) {
            return fail(pkg, errors, log,
                    "versionConstraint '" + constraint.raw() + "' has a bound that is not a valid version");
        }

        Map<String, Semver> parsedVersions = new LinkedHashMap<>();
        for (String version : pkg.versions()) {
            Semver semVer = Semver.coerce(version);
            if (semVer == null) {
                return fail(pkg, errors, log,
                        "versionConstraint '" + constraint.raw() + "' declared, but version '" + version
                                + "' is not a valid version");
            }
            parsedVersions.put(version, semVer);
        }
        if (parsedVersions.isEmpty()) {
            return pkg;
        }

        Semver upper = constraint.isUpperLatest()
                ? parsedVersions.values().stream().max(Semver::compareTo).orElseThrow()
                : upperBound;
        List<String> matching = new ArrayList<>();
        for (String version : pkg.versions()) {
            if (withinRange(parsedVersions.get(version), lowerBound, constraint.lowerInclusive(),
                    upper, constraint.upperInclusive())) {
                matching.add(version);
            }
        }
        log.info("versionConstraint '" + constraint.raw() + "' narrowed versions " + pkg.versions() + " to " + matching);
        return pkg.withVersions(matching);
    }

    private static boolean withinRange(Semver version, Semver lower, boolean lowerInclusive,
                                       Semver upper, boolean upperInclusive) {
        boolean aboveLower = lowerInclusive ? version.isGreaterThanOrEqualTo(lower) : version.isGreaterThan(lower);
        boolean belowUpper = upperInclusive ? version.isLowerThanOrEqualTo(upper) : version.isLowerThan(upper);
        return aboveLower && belowUpper;
    }

    private static PackageDefinition fail(PackageDefinition pkg, List<PackageConversionException> errors,
                                          TaggedLogger logger, String message) {
        logger.error("Skipping package: " + message);
        errors.add(new PackageConversionException(pkg.group() + ":" + pkg.artifactId(), message));
        return null;
    }
}
