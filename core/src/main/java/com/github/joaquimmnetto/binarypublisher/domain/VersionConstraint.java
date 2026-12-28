package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A package's {@code versionConstraint} — a range narrowing which resolved versions get built,
 * e.g. {@code [4,latest[} or {@code [4.1.2,5.0.3[}.
 */
public record VersionConstraint(
        String raw,
        String lowerBound,
        boolean lowerInclusive,
        String upperBound,
        boolean upperInclusive
) {

    public static final String LATEST = "latest";
    private static final Pattern PATTERN = Pattern.compile("^([\\[\\]])\\s*([^,]+?)\\s*,\\s*([^\\[\\]]+?)\\s*([\\[\\]])$");

    public boolean isUpperLatest() {
        return upperBound.equalsIgnoreCase(LATEST);
    }

    public static VersionConstraint parse(String raw) {
        Matcher matcher = PATTERN.matcher(raw);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "versionConstraint '" + raw + "' is not a valid range — expected e.g. '[4.1.2,5.0.3[' or '[4,latest['");
        }
        String openBracket = matcher.group(1);
        String lowerBound = matcher.group(2);
        String upperBound = matcher.group(3);
        String closeBracket = matcher.group(4);
        return new VersionConstraint(raw, lowerBound, "[".equals(openBracket), upperBound, "]".equals(closeBracket));
    }
}
