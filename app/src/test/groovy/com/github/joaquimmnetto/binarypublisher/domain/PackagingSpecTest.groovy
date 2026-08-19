package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification

class PackagingSpecTest extends Specification {

    def "parses single_binary_pattern alone"() {
        when:
        def spec = PackagingSpec.parse([single_binary_pattern: '.*/ccache'])

        then:
        spec.singleBinaryPattern == '.*/ccache'
        !spec.ignoreBaseDir
        spec.includePatterns == []
        spec.excludePatterns == []
    }

    def "parses ignore_base_dir, include_pattern, and exclude_pattern as a list-based filter block"() {
        when:
        def spec = PackagingSpec.parse([
                ignore_base_dir: true,
                include_pattern: ['.*/bin/.*\\.bin$'],
                exclude_pattern: ['.*/bin/.*\\.exe$', '.*/bin/.*\\.dll$'],
        ])

        then:
        spec.ignoreBaseDir
        spec.includePatterns == ['.*/bin/.*\\.bin$']
        spec.excludePatterns == ['.*/bin/.*\\.exe$', '.*/bin/.*\\.dll$']
        spec.singleBinaryPattern == null
    }

    def "defaults ignore_base_dir to false and include/exclude to empty lists when absent"() {
        when:
        def spec = PackagingSpec.parse([:])

        then:
        !spec.ignoreBaseDir
        spec.includePatterns == []
        spec.excludePatterns == []
        spec.singleBinaryPattern == null
    }

    def "treats a scalar include_pattern/exclude_pattern (not a list) as absent, rather than throwing"() {
        when:
        def spec = PackagingSpec.parse([include_pattern: '.*/bin/.*\\.bin$'])

        then:
        spec.includePatterns == []
    }

    def "throws when single_binary_pattern is combined with a non-empty include_pattern"() {
        when:
        PackagingSpec.parse([single_binary_pattern: '.*/ccache', include_pattern: ['.*/bin/.*']])

        then:
        thrown(IllegalArgumentException)
    }

    def "throws when single_binary_pattern is combined with a non-empty exclude_pattern"() {
        when:
        PackagingSpec.parse([single_binary_pattern: '.*/ccache', exclude_pattern: ['.*/bin/.*\\.exe$']])

        then:
        thrown(IllegalArgumentException)
    }

    def "does not throw when single_binary_pattern is combined with an empty include/exclude list"() {
        when:
        def spec = PackagingSpec.parse([single_binary_pattern: '.*/ccache', include_pattern: [], exclude_pattern: []])

        then:
        spec.singleBinaryPattern == '.*/ccache'
    }

    def "two specs parsed from the same shape are value-equal"() {
        expect:
        PackagingSpec.parse([single_binary_pattern: '.*/ccache', ignore_base_dir: true]) ==
                PackagingSpec.parse([single_binary_pattern: '.*/ccache', ignore_base_dir: true])
    }
}
