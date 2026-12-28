package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification
import spock.lang.Unroll

class PlatformPublicationSpec extends Specification {

    @Unroll
    def "parse splits classifier #classifier into os/arch/release"(String classifier, String os, String arch, String release) {
        when:
        def platform = PlatformPublication.parse(classifier)

        then:
        platform.osPrefix == os
        platform.archSegment == arch
        platform.releaseSuffix == release
        platform.autoSelectableOnHost() == !release

        where:
        classifier              | os      | arch      | release
        'linux-x86_64'          | 'linux' | 'x86_64'  | null
        'windows-x86_64'        | 'windows' | 'x86_64' | null
        'osx-aarch_64'          | 'osx'   | 'aarch_64'| null
        'linux-aarch_64'        | 'linux' | 'aarch_64'| null
        'linux-x86_64-musl'     | 'linux' | 'x86_64'  | 'musl'
    }

    def "gradle attributes include native os/arch for auto-selectable classifiers"() {
        when:
        def attrs = PlatformPublication.parse('linux-x86_64').gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_RUNTIME)

        then:
        attrs['org.gradle.usage'] == 'java-runtime'
        attrs['org.gradle.native.operatingSystem'] == 'linux'
        attrs['org.gradle.native.architecture'] == 'x86-64'
    }

    def "gradle api attributes use java-api usage"() {
        expect:
        PlatformPublication.parse('osx-aarch_64').gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_API)['org.gradle.usage'] == 'java-api'
    }

    def "gradle attributes omit native os/arch for release-suffixed classifiers"() {
        when:
        def attrs = PlatformPublication.parse('linux-x86_64-musl').gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_RUNTIME)

        then:
        !attrs.containsKey('org.gradle.native.operatingSystem')
        !attrs.containsKey('org.gradle.native.architecture')
    }

    def "maven activation for release suffix is manual only"() {
        when:
        def activation = PlatformPublication.parse('linux-x86_64-musl').mavenProfileActivation()

        then:
        !activation.activeByDefault
        activation.os == null
    }

    @Unroll
    def "mavenActivationOs maps #classifier to JVM os.arch #expectedArch"(String classifier, String expectedArch) {
        expect:
        PlatformPublication.parse(classifier).mavenActivationOs().arch == expectedArch

        where:
        classifier       | expectedArch
        'linux-x86_64'   | 'amd64'
        'windows-x86_64' | 'amd64'
        'osx-x86_64'     | 'x86_64'
        'osx-aarch_64'   | 'aarch64'
        'linux-aarch_64' | 'aarch64'
    }

    @Unroll
    def "parse rejects invalid classifier #classifier"(String classifier) {
        when:
        PlatformPublication.parse(classifier)

        then:
        thrown(IllegalArgumentException)

        where:
        classifier << [null, '', '   ', 'linux', 'linux-', '-x86_64']
    }

    @Unroll
    def "compact constructor rejects blank components (#classifier, #osPrefix, #archSegment)"(
            String classifier, String osPrefix, String archSegment) {
        when:
        new PlatformPublication(classifier, osPrefix, archSegment, null)

        then:
        thrown(IllegalArgumentException)

        where:
        classifier     | osPrefix | archSegment
        '   '          | 'linux'  | 'x86_64'
        'linux-x86_64' | '   '    | 'x86_64'
        'linux-x86_64' | 'linux'  | '   '
    }
}
