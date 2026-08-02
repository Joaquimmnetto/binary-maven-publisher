package org.example.pipeline

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

class PackagesPipelineTest extends Specification {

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
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ExpandPackageVariants(), new FetchVariantBinary(downloadDir, fakeDownloadService))

        when:
        pipeline.publishAll(new ReadPackagesConfig().read(yamlFile))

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

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(new ReadPackagesConfig().read(yamlFile))

        then:
        Files.list(localRepo).withCloseable { it.count() == 0 }
    }

    def "installs two variants of the same package under one artifactId, distinguished only by classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("multitool-linux"), "linux".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("multitool-windows"), "windows".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:multitool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBinary}
      - os: windows
        arch: x64
        path: ${windowsBinary}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(new ReadPackagesConfig().read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/multitool/1.0.0")
        Files.exists(installedDir.resolve("multitool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0-windows-x64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0.pom"))
    }

    def "converts a tar.gz binary resource to a nested zip before embedding it in the published jar"() {
        given:
        def tarGz = createTarGz(sourceDir.resolve("mytool.tar.gz"), ["bin/mytool": "tar.gz payload".bytes])
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:tarredtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        path: ${tarGz}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(new ReadPackagesConfig().read(yamlFile))

        then:
        def jarPath = localRepo.resolve("com/example/tarredtool/1.0.0/tarredtool-1.0.0-linux-x64.jar")
        Files.exists(jarPath)

        boolean verified = new JarFile(jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry("tarredtool-linux-x64")
            assert resourceEntry != null

            def nestedZipBytes = jar.getInputStream(resourceEntry).bytes
            // The bundled resource must be real zip bytes (BinaryWrapperMain.java's
            // isZipFile() magic-number check is the only signal it uses to decide whether to
            // extract a bundled resource as a folder or install it as a plain executable) —
            // a raw tar.gz would fail that check and be (wrongly) treated as a plain file.
            assert nestedZipBytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[]

            new ZipInputStream(new ByteArrayInputStream(nestedZipBytes)).withCloseable { zipIn ->
                def entry = zipIn.nextEntry
                assert entry.name == "bin/mytool"
                assert new String(zipIn.bytes) == "tar.gz payload"
            }
            true
        }
        verified
    }

    private static Path createTarGz(Path destination, Map<String, byte[]> entries) {
        new GZIPOutputStream(Files.newOutputStream(destination)).withCloseable { gzOut ->
            new TarArchiveOutputStream(gzOut).withCloseable { tarOut ->
                entries.each { name, content ->
                    def entry = new TarArchiveEntry(name)
                    entry.size = content.length
                    tarOut.putArchiveEntry(entry)
                    tarOut.write(content)
                    tarOut.closeArchiveEntry()
                }
            }
        }
        destination
    }
}
