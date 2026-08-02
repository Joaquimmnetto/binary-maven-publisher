package org.example.service

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

class PackagingServiceTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path localRepo

    @TempDir
    Path sourceDir

    def "packages a single file binary, builds its jar, and installs it to the local repo under its classifier"() {
        given:
        def binaryPath = Files.write(sourceDir.resolve("mytool"), "#!/bin/sh\necho hi\n".bytes)

        when:
        new PackagingService(stagingDir, localRepo)
                .packageAndPublish(binaryPath, "com.example", "mytool", "1.0.0", "linux-x64")

        then:
        def projectDir = stagingDir.resolve("mytool-linux-x64")
        Files.exists(projectDir.resolve("pom.xml"))
        Files.exists(projectDir.resolve("src/main/resources/mytool-linux-x64"))
        Files.exists(projectDir.resolve("src/main/java/com/example/MytoolLinuxX64WrapperMain.java"))
        Files.exists(projectDir.resolve("target/mytool-linux-x64-1.0.0.jar"))

        // The generated pom must declare the real (plain) Maven artifactId, not the
        // classifier-suffixed staging name — Gradle's module metadata validation rejects a
        // mismatch here even though Maven's own resolver doesn't care.
        projectDir.resolve("pom.xml").text.contains("<artifactId>mytool</artifactId>")

        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
    }

    def "packages a directory binary as a zipped resource and installs it to the local repo under its classifier"() {
        given:
        def toolDir = Files.createDirectories(sourceDir.resolve("mytooldir-dir"))
        Files.write(toolDir.resolve("bin.sh"), "echo hi".bytes)

        when:
        new PackagingService(stagingDir, localRepo)
                .packageAndPublish(toolDir, "com.example", "mytooldir", "2.0.0", "windows-x64")

        then:
        def installedDir = localRepo.resolve("com/example/mytooldir/2.0.0")
        Files.exists(installedDir.resolve("mytooldir-2.0.0-windows-x64.jar"))
        Files.exists(installedDir.resolve("mytooldir-2.0.0.pom"))
    }

    def "converts a tar.gz binary resource to a nested zip before embedding it in the published jar"() {
        given:
        def tarGz = createTarGz(sourceDir.resolve("mytool.tar.gz"), ["bin/mytool": "tar.gz payload".bytes])

        when:
        new PackagingService(stagingDir, localRepo)
                .packageAndPublish(tarGz, "com.example", "tarredtool", "1.0.0", "linux-x64")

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

    def "installs two variants of the same package under one artifactId, distinguished only by classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("multitool-linux"), "linux".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("multitool-windows"), "windows".bytes)
        def packagingService = new PackagingService(stagingDir, localRepo)

        when:
        packagingService.packageAndPublish(linuxBinary, "com.example", "multitool", "1.0.0", "linux-x64")
        packagingService.packageAndPublish(windowsBinary, "com.example", "multitool", "1.0.0", "windows-x64")

        then:
        def installedDir = localRepo.resolve("com/example/multitool/1.0.0")
        Files.exists(installedDir.resolve("multitool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0-windows-x64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0.pom"))
    }
}
