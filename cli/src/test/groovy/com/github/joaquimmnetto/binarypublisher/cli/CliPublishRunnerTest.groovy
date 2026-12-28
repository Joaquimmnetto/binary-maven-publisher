package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class CliPublishRunnerTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path downloadDir

    @TempDir
    Path localRepo

    @TempDir
    Path configDir

    @TempDir
    Path sourceDir

    def "reads YAML, builds via core pipeline, and publishes jars plus POM and Gradle module metadata"() {
        given:
        def linuxBin = Files.write(sourceDir.resolve("tool-linux"), "linux".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:clitool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBin}
""")
        def config = PackagesConfigFactory.read(yamlFile)

        when:
        def result = new CliPublishRunner(stagingDir, downloadDir, localRepo).publishAll(config)

        then:
        result.isSuccess()
        result.errors().isEmpty()
        result.value().size() == 1
        result.value()[0].artifactId == "clitool"
        def installedDir = localRepo.resolve("com/example/clitool/1.0.0")
        Files.exists(installedDir.resolve("clitool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("clitool-1.0.0-universal.jar"))
        Files.exists(installedDir.resolve("clitool-1.0.0.pom"))
        Files.exists(installedDir.resolve("clitool-1.0.0.module"))
    }

    def "publishes POM-only metadata for musl-only packages"() {
        given:
        def muslBin = Files.write(sourceDir.resolve("musl-tool"), "musl".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:musltool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        release: musl
        path: ${muslBin}
""")
        def config = PackagesConfigFactory.read(yamlFile)

        when:
        def result = new CliPublishRunner(stagingDir, downloadDir, localRepo).publishAll(config)

        then:
        result.isSuccess()
        result.errors().isEmpty()
        result.value().size() == 1
        def installedDir = localRepo.resolve("com/example/musltool/1.0.0")
        Files.exists(installedDir.resolve("musltool-1.0.0-linux-x86_64-musl.jar"))
        Files.exists(installedDir.resolve("musltool-1.0.0.pom"))
        !Files.exists(installedDir.resolve("musltool-1.0.0.module"))
    }

    def "skips version metadata publish when a variant jar fails to publish"() {
        given:
        def linuxBin = Files.write(sourceDir.resolve("fail-linux"), "linux".bytes)
        def windowsBin = Files.write(sourceDir.resolve("fail-windows"), "windows".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:partialtool:
    versions: ["1.0.0"]
    universal_variant: false
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBin}
      - os: windows
        arch: x64
        path: ${windowsBin}
""")
        def metadataPublished = false
        def flakyPublisher = new PublishArtifact(localRepo) {
            @Override
            void publishVariantJarLocal(BuiltJar builtJar) {
                if (builtJar.classifier == "windows-x86_64") {
                    throw new IllegalStateException("simulated publish failure")
                }
                super.publishVariantJarLocal(builtJar)
            }

            @Override
            void publishVersionMetadataLocal(VersionMetadata metadata) {
                metadataPublished = true
                super.publishVersionMetadataLocal(metadata)
            }
        }
        def runner = new CliPublishRunner(stagingDir, downloadDir, localRepo, null, null, flakyPublisher)

        when:
        def result = runner.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        result.hasErrors()
        result.value().isEmpty()
        result.errors().size() == 1
        result.errors()[0].packageName == "com.example:partialtool:1.0.0:windows-x86_64"
        !metadataPublished
        def installedDir = localRepo.resolve("com/example/partialtool/1.0.0")
        Files.exists(installedDir.resolve("partialtool-1.0.0-linux-x86_64.jar"))
        !Files.exists(installedDir.resolve("partialtool-1.0.0.pom"))
    }

    def "records metadata publish failure as PackageConversionException"() {
        given:
        def linuxBin = Files.write(sourceDir.resolve("meta-fail-linux"), "linux".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:metafailtool:
    versions: ["1.0.0"]
    universal_variant: false
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBin}
""")
        def failingMetadataPublisher = new PublishArtifact(localRepo) {
            @Override
            void publishVersionMetadataLocal(VersionMetadata metadata) {
                throw new IllegalStateException("metadata install failed")
            }
        }
        def runner = new CliPublishRunner(stagingDir, downloadDir, localRepo, null, null, failingMetadataPublisher)

        when:
        def result = runner.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        result.hasErrors()
        result.value().isEmpty()
        result.errors().size() == 1
        result.errors()[0].packageName == "com.example:metafailtool:1.0.0"
        Files.exists(localRepo.resolve("com/example/metafailtool/1.0.0/metafailtool-1.0.0-linux-x86_64.jar"))
        !Files.exists(localRepo.resolve("com/example/metafailtool/1.0.0/metafailtool-1.0.0.pom"))
    }

    def "combines upstream pipeline errors with downstream publish errors"() {
        given:
        def linuxBin = Files.write(sourceDir.resolve("combined-linux"), "linux".bytes)
        def badDir = Files.createDirectories(sourceDir.resolve("bad-dir"))
        Files.write(badDir.resolve("other.bin"), "nope".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:badbuild:
    versions: ["1.0.0"]
    packaging:
      single_binary_pattern: 'no-match-pattern'
    variant_binaries:
      - os: linux
        arch: x64
        path: ${badDir}
  com.example:badpublish:
    versions: ["1.0.0"]
    universal_variant: false
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBin}
""")
        def failingPublisher = new PublishArtifact(localRepo) {
            @Override
            void publishVariantJarLocal(BuiltJar builtJar) {
                throw new IllegalStateException("jar publish failed")
            }
        }
        def runner = new CliPublishRunner(stagingDir, downloadDir, localRepo, null, null, failingPublisher)

        when:
        def result = runner.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        result.hasErrors()
        result.value().isEmpty()
        result.errors()*.packageName as Set == [
                "com.example:badbuild:1.0.0:linux-x86_64",
                "com.example:badpublish:1.0.0:linux-x86_64",
        ] as Set
    }
}
