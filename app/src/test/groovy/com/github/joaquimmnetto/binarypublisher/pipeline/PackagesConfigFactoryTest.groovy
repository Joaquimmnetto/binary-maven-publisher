package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfigFactory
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
        nodejs.variants[0].classifier() == "linux-x64"
        nodejs.variants[0].resolveUrl("22.14.0").toString() ==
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
        examplecli.variants[0].classifier() == "linux-x64-musl"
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
