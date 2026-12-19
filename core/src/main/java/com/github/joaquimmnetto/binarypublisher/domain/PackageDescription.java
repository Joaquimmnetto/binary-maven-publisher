package com.github.joaquimmnetto.binarypublisher.domain;

/**
 * The Maven identity of one built variant — group/artifactId/version plus an optional classifier.
 */
public record PackageDescription(String group, String artifactId, String version, String classifier) {

    public static final String UNIVERSAL_CLASSIFIER = "universal";

    public PackageDescription(String group, String artifactId, String version) {
        this(group, artifactId, version, null);
    }

    public String stagingName() {
        if (classifier != null && !classifier.isEmpty()) {
            return artifactId + "-" + classifier + "-" + version;
        }
        return artifactId + "-" + version;
    }

    public String getFullName() {
        return fullName();
    }

    public String fullName() {
        StringBuilder sb = new StringBuilder();
        appendSegment(sb, group);
        appendSegment(sb, artifactId);
        appendSegment(sb, version);
        appendSegment(sb, classifier);
        return sb.toString();
    }

    public PackageDescription withClassifier(String newClassifier) {
        return new PackageDescription(group, artifactId, version, newClassifier);
    }

    private static void appendSegment(StringBuilder sb, String value) {
        if (value == null || value.isEmpty()) {
            return;
        }
        if (sb.length() > 0) {
            sb.append(':');
        }
        sb.append(value);
    }
}
