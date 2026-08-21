package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfigFactory
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class PackagesConfigFactoryTest extends Specification {

    @TempDir
    Path tempDir

    def "parses a fully specified package with explicit versions and variants"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:nodejs:
    versions: [22.14.0, 24.2.0]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://nodejs.org/dist/%VERSION%/node-%VERSION%-linux-x64.tar.xz
      - os: windows
        arch: x64
        url: https://nodejs.org/dist/%VERSION%/node-%VERSION%-win-x64.zip
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.packages.size() == 1
        def nodejs = config.packages[0]
        nodejs.group == "com.joaquimmnetto.binaries"
        nodejs.artifactId == "nodejs"
        nodejs.versions == ["22.14.0", "24.2.0"]
        nodejs.variants.size() == 2
        nodejs.variants[0].downloadable
        nodejs.variants[0].classifier() == "linux-x86_64"
        nodejs.variants[0].resolveUrl("22.14.0", nodejs.variants[0].remoteSources[0].template).toString() ==
                "https://nodejs.org/dist/22.14.0/node-22.14.0-linux-x64.tar.xz"
    }

    def "leaves an underspecified package with no versions or variants"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:ruby:
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def ruby = config.packages[0]
        ruby.artifactId == "ruby"
        ruby.versions.isEmpty()
        ruby.variants.isEmpty()
    }

    def "parses a variant that uses a local path instead of a URL"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:mytool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        path: /opt/builds/mytool-%VERSION%-%OS%-%ARCH%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def variant = config.packages[0].variants[0]
        variant.local
        !variant.downloadable
        variant.resolvePath("1.0.0").toString() == "/opt/builds/mytool-1.0.0-linux-x64.bin"
    }

    def "treats a variant without a download URL (e.g. github-release-only) as not downloadable"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:examplecli:
    github: octo-org/example-cli
    versions:
      from_github: true
    variant_binaries:
      - os: linux
        arch: x64
        release: musl
        github_release: v%VERSION%/examplecli-x86_64-unknown-linux-musl
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def examplecli = config.packages[0]
        examplecli.githubRepo == "octo-org/example-cli"
        examplecli.versionsFromGithub
        examplecli.versions.isEmpty()
        !examplecli.variants[0].downloadable
        examplecli.variants[0].githubRelease
        examplecli.variants[0].classifier() == "linux-x86_64-musl"
    }

    def "a package can declare a github repo while still listing its versions explicitly"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:manualtool:
    github: com.example/manualtool
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/manualtool-linux-x64
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def pkg = config.packages[0]
        pkg.githubRepo == "com.example/manualtool"
        !pkg.versionsFromGithub
        pkg.versions == ["1.0.0"]
    }

    def "parses a versionConstraint nested under a from_github versions map"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:ccache:
    github: ccache/ccache
    versions:
      from_github: true
      constraint: '[4,latest['
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/ccache-linux-x64
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def pkg = config.packages[0]
        pkg.versionsFromGithub
        pkg.versionConstraint == VersionConstraint.parse("[4,latest[")
    }

    def "leaves versionConstraint null when a package has no constraint declared"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:examplecli:
    github: octo-org/example-cli
    versions:
      from_github: true
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/examplecli-linux
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.packages[0].versionConstraint == null
    }

    def "ignores a constraint declared on an explicit versions list, since it isn't the from_github map form"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:mytool:
    versions: ["1.0.0", "2.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.packages[0].versionConstraint == null
        config.packages[0].versions == ["1.0.0", "2.0.0"]
    }

    def "reads the github bearer token from the top-level github section"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
github:
  token: ghp_exampleToken123
packages:
  com.example:ruby:
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.githubToken == "ghp_exampleToken123"
    }

    def "parses a package-root packaging block"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:ccache:
    github: ccache/ccache
    versions: ["4.10.2"]
    packaging:
      single_binary_pattern: '.*/ccache'
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/ccache-linux-x64
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def pkg = config.packages[0]
        pkg.packaging.singleBinaryPattern == '.*/ccache'
        pkg.variants[0].packaging == null
    }

    def "parses a variant-level packaging block independently of the package root's"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:ccache:
    github: ccache/ccache
    versions: ["4.10.2"]
    packaging:
      single_binary_pattern: '.*/ccache'
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/ccache-linux-x64
      - os: windows
        arch: x64
        github_release: v%VERSION%/ccache-windows-x64
        packaging:
          single_binary_pattern: '.*/ccache\\.exe'
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def pkg = config.packages[0]
        pkg.packaging.singleBinaryPattern == '.*/ccache'
        pkg.variants[0].packaging == null
        pkg.variants[1].packaging.singleBinaryPattern == '.*/ccache\\.exe'
    }

    def "leaves packaging null at both levels when not declared"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:mytool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.packages[0].packaging == null
        config.packages[0].variants[0].packaging == null
    }

    def "throws when a package-root packaging block combines single_binary_pattern with include_pattern"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:ccache:
    versions: ["4.10.2"]
    packaging:
      single_binary_pattern: '.*/ccache'
      include_pattern: ['.*/bin/.*']
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/ccache-%VERSION%.tar.xz
''')

        when:
        PackagesConfigFactory.read(yaml)

        then:
        thrown(IllegalArgumentException)
    }

    def "throws when a variant-level packaging block combines single_binary_pattern with exclude_pattern"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.joaquimmnetto.binaries:ccache:
    versions: ["4.10.2"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/ccache-%VERSION%.tar.xz
        packaging:
          single_binary_pattern: '.*/ccache'
          exclude_pattern: ['.*/bin/.*\\.exe$']
''')

        when:
        PackagesConfigFactory.read(yaml)

        then:
        thrown(IllegalArgumentException)
    }

    def "parses multiple url entries as an ordered fallback list"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url:
          - https://example.org/primary-%VERSION%.bin
          - https://example.org/backup-%VERSION%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def sources = config.packages[0].variants[0].remoteSources
        sources.size() == 2
        sources[0].kind == VariantRemoteSource.Kind.URL
        sources[0].template == "https://example.org/primary-%VERSION%.bin"
        sources[1].template == "https://example.org/backup-%VERSION%.bin"
    }

    def "parses a sources list mixing url and github_release in declaration order"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    github: octo-org/mytool
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        sources:
          - url: https://example.org/mytool-%VERSION%.bin
          - github_release: v%VERSION%/mytool-linux
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        def sources = config.packages[0].variants[0].remoteSources
        sources*.kind == [VariantRemoteSource.Kind.URL, VariantRemoteSource.Kind.GITHUB_RELEASE]
    }

    def "defaults universalVariant to true when not declared"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.packages[0].universalVariant
    }

    def "parses an explicit universal_variant: false"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    versions: ["1.0.0"]
    universal_variant: false
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        !config.packages[0].universalVariant
    }

    def "parses an explicit universal_variant: true"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    versions: ["1.0.0"]
    universal_variant: true
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%.bin
''')

        when:
        def config = PackagesConfigFactory.read(yaml)

        then:
        config.packages[0].universalVariant
    }

    def "has no github token when neither the yaml nor the environment declares one"() {
        given:
        def yaml = Files.writeString(tempDir.resolve("packages.yaml"), '''
packages:
  com.example:ruby:
''')

        expect:
        // Only meaningful when GITHUB_TOKEN/GH_TOKEN aren't already set in this environment —
        // CI systems (e.g. GitHub Actions) often export GITHUB_TOKEN automatically, so this
        // assertion is skipped rather than asserted unconditionally to avoid a flaky test.
        System.getenv("GITHUB_TOKEN") || System.getenv("GH_TOKEN") ||
                PackagesConfigFactory.read(yaml).githubToken == null
    }
}
