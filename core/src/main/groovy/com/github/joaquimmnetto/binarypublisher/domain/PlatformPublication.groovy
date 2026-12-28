package com.github.joaquimmnetto.binarypublisher.domain

import org.apache.maven.model.Activation
import org.apache.maven.model.ActivationOS

/**
 * Maps a Maven classifier ({@code linux-x86_64}, {@code osx-aarch_64}, {@code linux-x86_64-musl}, …)
 * to Maven profile OS activation and Gradle Module Metadata native attributes.
 */
class PlatformPublication {

    final String classifier
    final String osPrefix
    final String archSegment
    /** Optional suffix after {@code os-arch}, e.g. {@code musl} — not auto-selected on hosts. */
    final String releaseSuffix

    private PlatformPublication(String classifier, String osPrefix, String archSegment, String releaseSuffix) {
        this.classifier = classifier
        this.osPrefix = osPrefix
        this.archSegment = archSegment
        this.releaseSuffix = releaseSuffix
    }

    static PlatformPublication parse(String classifier) {
        if (!classifier?.trim()) {
            throw new IllegalArgumentException("classifier cannot be blank")
        }
        def parts = classifier.split('-', 3)
        if (parts.length < 2) {
            throw new IllegalArgumentException("unrecognized classifier format: ${classifier}")
        }
        String osPrefix = parts[0]
        String archSegment = parts[1]
        String releaseSuffix = parts.length > 2 ? parts[2..-1].join('-') : null
        new PlatformPublication(classifier, osPrefix, archSegment, releaseSuffix)
    }

    boolean autoSelectableOnHost() {
        !releaseSuffix && knownPlatform()
    }

    /** {@code linux}, {@code osx}, or {@code windows} prefix in the classifier. */
    boolean knownPlatform() {
        osPrefix in ['linux', 'osx', 'windows']
    }

    /** Maven {@link ActivationOS} for aggregator POM profiles. */
    ActivationOS mavenActivationOs() {
        def activationOs = new ActivationOS()
        switch (osPrefix) {
            case 'linux':
                activationOs.family = 'unix'
                activationOs.name = 'linux'
                activationOs.arch = mavenArch(osPrefix, archSegment)
                break
            case 'osx':
                activationOs.family = 'mac'
                activationOs.arch = mavenArch(osPrefix, archSegment)
                break
            case 'windows':
                activationOs.family = 'windows'
                activationOs.arch = mavenArch(osPrefix, archSegment)
                break
            default:
                throw new IllegalArgumentException("unsupported os in classifier: ${classifier}")
        }
        return activationOs
    }

    Activation mavenProfileActivation() {
        def activation = new Activation()
        if (releaseSuffix || !knownPlatform()) {
            activation.activeByDefault = false
            return activation
        }
        activation.os = mavenActivationOs()
        return activation
    }

    static final String GRADLE_USAGE_RUNTIME = 'java-runtime'
    static final String GRADLE_USAGE_API = 'java-api'

    /** @param usage {@link #GRADLE_USAGE_RUNTIME} or {@link #GRADLE_USAGE_API} */
    Map<String, String> gradleVariantAttributes(String usage) {
        def attrs = [
                'org.gradle.category'            : 'library',
                'org.gradle.usage'                 : usage,
                'org.gradle.libraryelements'       : 'jar',
                'org.gradle.dependency.bundling'   : 'external',
                'org.gradle.jvm.environment'       : 'standard-jvm',
        ]
        if (autoSelectableOnHost()) {
            attrs['org.gradle.native.operatingSystem'] = gradleOperatingSystem()
            attrs['org.gradle.native.architecture'] = gradleArchitecture()
        }
        return attrs
    }

    String gradleVariantName() {
        classifier.replace('-', '_')
    }

    private String gradleOperatingSystem() {
        switch (osPrefix) {
            case 'linux': return 'linux'
            case 'windows': return 'windows'
            case 'osx': return 'macos'
            case 'freebsd': return 'freebsd'
            default: throw new IllegalArgumentException("unsupported os: ${osPrefix}")
        }
    }

    private String gradleArchitecture() {
        switch (archSegment) {
            case 'x86_64': return 'x86-64'
            case 'aarch_64': return 'aarch64'
            case 'x86_32': return 'x86'
            case 'riscv64': return 'riscv64'
            default: throw new IllegalArgumentException("unsupported arch in classifier: ${classifier}")
        }
    }

    private static String mavenArch(String osPrefix, String archSegment) {
        switch (archSegment) {
            case 'x86_64': return osPrefix == 'osx' ? 'x86_64' : 'amd64'
            case 'aarch_64': return 'aarch64'
            case 'x86_32': return 'x86'
            case 'riscv64': return 'riscv64'
            default: return archSegment
        }
    }
}
