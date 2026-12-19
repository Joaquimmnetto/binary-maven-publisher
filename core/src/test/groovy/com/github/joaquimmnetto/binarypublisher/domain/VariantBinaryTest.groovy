package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification
import spock.lang.Unroll

class VariantBinaryTest extends Specification {

    @Unroll
    def "classifier normalizes YAML os/arch like os-maven-plugin (#yamlOs, #yamlArch -> #expected)"() {
        expect:
        VariantBinary.fromUrl(yamlOs, yamlArch, null, 'https://example.invalid/x').classifier() == expected

        where:
        yamlOs     | yamlArch   | expected
        'linux'    | 'x64'      | 'linux-x86_64'
        'windows'  | 'x64'      | 'windows-x86_64'
        'macos'    | 'arm64'    | 'osx-aarch_64'
        'linux'    | 'arm64'    | 'linux-aarch_64'
        'osx'      | 'x86_64'   | 'osx-x86_64'
        'linux'    | 'x86_64'   | 'linux-x86_64'
    }

    def "classifier appends release suffix after normalized os-arch base"() {
        expect:
        VariantBinary.fromGithubRelease('linux', 'x64', 'musl', 'v%VERSION%/tool').classifier() ==
                'linux-x86_64-musl'
    }

    def "VariantRemoteSource rejects null kind"() {
        when:
        new VariantRemoteSource(null, 'https://example.invalid/tool')

        then:
        thrown(NullPointerException)
    }

    @Unroll
    def "VariantRemoteSource rejects null or blank template (#template)"(String template) {
        when:
        VariantRemoteSource.url(template)

        then:
        thrown(IllegalArgumentException)

        where:
        template << [null, '', '   ']
    }

    def "fromSources preserves remote sources and defensively copies the input list"() {
        given:
        def sources = [
                VariantRemoteSource.url('https://example.invalid/tool.tar.gz'),
                VariantRemoteSource.githubRelease('v%VERSION%/tool'),
        ]
        def packaging = new PackagingSpec(null, false, ['bin/tool'], [])

        when:
        def withoutPackaging = VariantBinary.fromSources('linux', 'x64', null, sources)
        def withPackaging = VariantBinary.fromSources('linux', 'x64', 'musl', sources, packaging)
        sources.clear()

        then:
        withoutPackaging.remoteSources().size() == 2
        withoutPackaging.packaging() == null
        withoutPackaging.pathTemplate() == null
        withPackaging.remoteSources().size() == 2
        withPackaging.packaging() == packaging
        withPackaging.classifier() == 'linux-x86_64-musl'
    }

    def "fromUrl and fromGithubRelease yield empty remoteSources for null template"() {
        expect:
        VariantBinary.fromUrl('linux', 'x64', null, null).remoteSources().isEmpty()
        VariantBinary.fromGithubRelease('linux', 'x64', null, null).remoteSources().isEmpty()
    }

    @Unroll
    def "fromUrl and fromGithubRelease reject blank template (#template)"(String template) {
        when:
        VariantBinary.fromUrl('linux', 'x64', null, template)

        then:
        thrown(IllegalArgumentException)

        when:
        VariantBinary.fromGithubRelease('linux', 'x64', null, template)

        then:
        thrown(IllegalArgumentException)

        where:
        template << ['', '   ']
    }
}
