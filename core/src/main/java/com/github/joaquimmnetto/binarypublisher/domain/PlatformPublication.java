package com.github.joaquimmnetto.binarypublisher.domain;

import org.apache.maven.model.Activation;
import org.apache.maven.model.ActivationOS;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Maps a Maven classifier ({@code linux-x86_64}, {@code osx-aarch_64}, {@code linux-x86_64-musl}, ...)
 * to Maven profile OS activation and Gradle Module Metadata native attributes.
 */
public record PlatformPublication(
        String classifier,
        String osPrefix,
        String archSegment,
        String releaseSuffix
) {

    public static final String GRADLE_USAGE_RUNTIME = "java-runtime";
    public static final String GRADLE_USAGE_API = "java-api";
    private static final Set<String> KNOWN_PLATFORMS = Set.of("linux", "osx", "windows");

    public PlatformPublication {
        if (classifier == null || classifier.isBlank()) {
            throw new IllegalArgumentException("classifier cannot be blank");
        }
        if (osPrefix == null || osPrefix.isBlank()) {
            throw new IllegalArgumentException("osPrefix cannot be blank");
        }
        if (archSegment == null || archSegment.isBlank()) {
            throw new IllegalArgumentException("archSegment cannot be blank");
        }
    }

    public static PlatformPublication parse(String classifier) {
        if (classifier == null || classifier.isBlank()) {
            throw new IllegalArgumentException("classifier cannot be blank");
        }
        String[] parts = classifier.split("-", 3);
        if (parts.length < 2) {
            throw new IllegalArgumentException("unrecognized classifier format: " + classifier);
        }
        String osPrefix = parts[0];
        String archSegment = parts[1];
        String releaseSuffix = parts.length > 2 ? parts[2] : null;
        return new PlatformPublication(classifier, osPrefix, archSegment, releaseSuffix);
    }

    public boolean autoSelectableOnHost() {
        return (releaseSuffix == null || releaseSuffix.isEmpty()) && knownPlatform();
    }

    public boolean knownPlatform() {
        return KNOWN_PLATFORMS.contains(osPrefix);
    }

    public ActivationOS mavenActivationOs() {
        ActivationOS activationOs = new ActivationOS();
        switch (osPrefix) {
            case "linux":
                activationOs.setFamily("unix");
                activationOs.setName("linux");
                activationOs.setArch(mavenArch(osPrefix, archSegment));
                break;
            case "osx":
                activationOs.setFamily("mac");
                activationOs.setArch(mavenArch(osPrefix, archSegment));
                break;
            case "windows":
                activationOs.setFamily("windows");
                activationOs.setArch(mavenArch(osPrefix, archSegment));
                break;
            default:
                throw new IllegalArgumentException("unsupported os in classifier: " + classifier);
        }
        return activationOs;
    }

    public Activation mavenProfileActivation() {
        Activation activation = new Activation();
        if ((releaseSuffix != null && !releaseSuffix.isEmpty()) || !knownPlatform()) {
            activation.setActiveByDefault(false);
            return activation;
        }
        activation.setOs(mavenActivationOs());
        return activation;
    }

    public Map<String, String> gradleVariantAttributes(String usage) {
        Map<String, String> attrs = new LinkedHashMap<>();
        attrs.put("org.gradle.category", "library");
        attrs.put("org.gradle.usage", usage);
        attrs.put("org.gradle.libraryelements", "jar");
        attrs.put("org.gradle.dependency.bundling", "external");
        attrs.put("org.gradle.jvm.environment", "standard-jvm");
        if (autoSelectableOnHost()) {
            attrs.put("org.gradle.native.operatingSystem", gradleOperatingSystem());
            attrs.put("org.gradle.native.architecture", gradleArchitecture());
        }
        return attrs;
    }

    public String gradleVariantName() {
        return classifier.replace('-', '_');
    }

    private String gradleOperatingSystem() {
        return switch (osPrefix) {
            case "linux" -> "linux";
            case "windows" -> "windows";
            case "osx" -> "macos";
            case "freebsd" -> "freebsd";
            default -> throw new IllegalArgumentException("unsupported os: " + osPrefix);
        };
    }

    private String gradleArchitecture() {
        return switch (archSegment) {
            case "x86_64" -> "x86-64";
            case "aarch_64" -> "aarch64";
            case "x86_32" -> "x86";
            case "riscv64" -> "riscv64";
            default -> throw new IllegalArgumentException("unsupported arch in classifier: " + classifier);
        };
    }

    private static String mavenArch(String osPrefix, String archSegment) {
        return switch (archSegment) {
            case "x86_64" -> "osx".equals(osPrefix) ? "x86_64" : "amd64";
            case "aarch_64" -> "aarch64";
            case "x86_32" -> "x86";
            case "riscv64" -> "riscv64";
            default -> archSegment;
        };
    }
}
