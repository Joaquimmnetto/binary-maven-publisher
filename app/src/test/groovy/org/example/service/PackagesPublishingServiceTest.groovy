package org.example.service

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class PackagesPublishingServiceTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path downloadDir

    @TempDir
    Path localRepo

    @TempDir
    Path configDir

    def "reads, resolves, packages and publishes every package/version/variant declared in the yaml"() {
        given:
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%-%OS%-%ARCH%.bin
''')
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
                destination
            }
        }
        def service = new PackagesPublishingService(stagingDir, downloadDir, localRepo,
                new PackagesConfigService(), new PackageResolutionService(fakeDownloadService))

        when:
        service.publishAll(yamlFile)

        then:
        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
    }

    def "publishes nothing when the config has no resolvable packages"() {
        given:
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:ruby:
''')
        def service = new PackagesPublishingService(stagingDir, downloadDir, localRepo)

        when:
        service.publishAll(yamlFile)

        then:
        Files.list(localRepo).withCloseable { it.count() == 0 }
    }
}
