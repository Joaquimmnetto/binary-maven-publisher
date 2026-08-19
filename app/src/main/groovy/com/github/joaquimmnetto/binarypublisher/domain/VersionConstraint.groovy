package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

/**
 * A package's `versionConstraint` — a range narrowing which of its already-resolved versions
 * actually get published, e.g. {@code [4,latest[} or {@code [4.1.2,5.0.3[}. Standard half-open
 * interval notation: a bracket "pointing into" the range ({@code [} on the left, {@code ]} on the
 * right) is inclusive; a reversed bracket ({@code ]} on the left, {@code [} on the right) is
 * exclusive. The literal keyword {@code latest} is allowed as the upper bound and stands for
 * whatever the highest semver version actually resolved for that package turns out to be —
 * resolving that, and doing the actual range comparison, is {@code FilterPackageVersions}'s job;
 * this class only parses and holds the range's shape.
 */
@EqualsAndHashCode
class VersionConstraint {

    static final String LATEST = "latest"

    private static final String PATTERN = /^([\[\]])\s*([^,]+?)\s*,\s*([^\[\]]+?)\s*([\[\]])$/

    final String raw
    final String lowerBound
    final boolean lowerInclusive
    final String upperBound
    final boolean upperInclusive

    VersionConstraint(String raw, String lowerBound, boolean lowerInclusive, String upperBound, boolean upperInclusive) {
        this.raw = raw
        this.lowerBound = lowerBound
        this.lowerInclusive = lowerInclusive
        this.upperBound = upperBound
        this.upperInclusive = upperInclusive
    }

    boolean isUpperLatest() {
        upperBound.equalsIgnoreCase(LATEST)
    }

    static VersionConstraint parse(String raw) {
        def matcher = raw =~ PATTERN
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "versionConstraint '${raw}' is not a valid range — expected e.g. '[4.1.2,5.0.3[' or '[4,latest['")
        }
        String openBracket = matcher.group(1)
        String lowerBound = matcher.group(2)
        String upperBound = matcher.group(3)
        String closeBracket = matcher.group(4)
        new VersionConstraint(raw, lowerBound, openBracket == "[", upperBound, closeBracket == "]")
    }
}
