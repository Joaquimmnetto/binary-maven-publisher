package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification
import spock.lang.Unroll

class VariantBinaryTest extends Specification {

    @Unroll
    def "classifier normalizes YAML os/arch like os-maven-plugin (#yamlOs, #yamlArch -> #expected)"() {
        expect:
        new VariantBinary(yamlOs, yamlArch, null, 'https://example.invalid/x').classifier() == expected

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
        new VariantBinary('linux', 'x64', 'musl', null, null, 'v%VERSION%/tool').classifier() ==
                'linux-x86_64-musl'
    }
}
