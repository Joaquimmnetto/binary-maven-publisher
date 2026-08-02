package org.example.service

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class PackagesConfigServiceTest extends Specification {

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
        def config = new PackagesConfigService().read(yaml)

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
        def config = new PackagesConfigService().read(yaml)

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
        def config = new PackagesConfigService().read(yaml)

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
  com.joaquimmnetto.binaries:uvm:
    versions:
      from_github: true
    variant_binaries:
      - os: linux
        arch: x64
        release: musl
        github_release: v%VERSION%/uvm-x86_64-unknown-linux-musl
''')

        when:
        def config = new PackagesConfigService().read(yaml)

        then:
        def uvm = config.packages[0]
        uvm.versions.isEmpty()
        !uvm.variants[0].downloadable
        uvm.variants[0].classifier() == "linux-x64-musl"
    }
}
