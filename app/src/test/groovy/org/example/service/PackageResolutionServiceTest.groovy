package org.example.service

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.domain.VariantBinary
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class PackageResolutionServiceTest extends Specification {

    @TempDir
    Path downloadDir

    @TempDir
    Path sourceDir

    def "skips packages with no explicit versions"() {
        given:
        def pkg = new PackageDefinition("com.example", "ruby", [],
                [new VariantBinary("linux", "x64", null, "https://example.org/ruby-%VERSION%.tar.gz")])
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new PackageResolutionService().resolve(config, downloadDir)

        then:
        resolved.isEmpty()
    }

    def "skips variants with no download URL"() {
        given:
        def pkg = new PackageDefinition("com.example", "uvm", ["1.0.0"],
                [new VariantBinary("linux", "x64", null, null)])
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new PackageResolutionService().resolve(config, downloadDir)

        then:
        resolved.isEmpty()
    }

    def "resolves a local-path variant directly, without downloading, carrying its classifier"() {
        given:
        def binaryFile = Files.write(sourceDir.resolve("mytool"), "fake binary".bytes)
        def explodingDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                throw new AssertionError("should not download a local-path variant")
            }
        }
        def pkg = new PackageDefinition("com.example", "mytool", ["1.0.0"],
                [new VariantBinary("linux", "x64", null, null, binaryFile.toString())])
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new PackageResolutionService(explodingDownloadService).resolve(config, downloadDir)

        then:
        resolved.size() == 1
        resolved[0].binaryPath == binaryFile
        resolved[0].group == "com.example"
        resolved[0].artifactId == "mytool"
        resolved[0].version == "1.0.0"
        resolved[0].classifier == "linux-x64"
    }

    def "skips a local-path variant whose file does not exist on disk"() {
        given:
        def pkg = new PackageDefinition("com.example", "mytool", ["1.0.0"],
                [new VariantBinary("linux", "x64", null, null, sourceDir.resolve("missing").toString())])
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new PackageResolutionService().resolve(config, downloadDir)

        then:
        resolved.isEmpty()
    }

    def "gives every variant of the same package the same artifactId but a distinct classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("nodejs-linux"), "linux binary".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("nodejs-windows"), "windows binary".bytes)
        def pkg = new PackageDefinition("com.example", "nodejs", ["1.0.0"],
                [new VariantBinary("linux", "x64", null, null, linuxBinary.toString()),
                 new VariantBinary("windows", "x64", null, null, windowsBinary.toString())])
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new PackageResolutionService().resolve(config, downloadDir)

        then:
        resolved.size() == 2
        resolved.every { it.artifactId == "nodejs" }
        resolved.collect { it.classifier } as Set == ["linux-x64", "windows-x64"] as Set
    }
}
