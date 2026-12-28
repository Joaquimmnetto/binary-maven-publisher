package com.github.joaquimmnetto.binarypublisher.pipeline

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipFile

class NormalizeArchiveTest extends Specification {

    @TempDir
    Path tempDir

    def "recognizes a genuine tar.gz/tgz only when both the extension and the gzip signature match"() {
        given:
        def realTarGz = createTarGz(tempDir.resolve("tool.tar.gz"), ["a": "b".bytes])
        def realTgz = createTarGz(tempDir.resolve("tool.tgz"), ["a": "b".bytes])
        def wrongExtension = createTarGz(tempDir.resolve("tool.bin"), ["a": "b".bytes])
        def wrongContent = Files.write(tempDir.resolve("fake.tar.gz"), "not actually gzip".bytes)

        expect:
        NormalizeArchive.isConvertibleArchive(realTarGz)
        NormalizeArchive.isConvertibleArchive(realTgz)
        !NormalizeArchive.isConvertibleArchive(wrongExtension)
        !NormalizeArchive.isConvertibleArchive(wrongContent)
    }

    def "recognizes xz content by its magic number alone, regardless of extension"() {
        given:
        def conventionallyNamed = createTarXz(tempDir.resolve("tool.tar.xz"), ["a": "b".bytes])
        def oddlyNamed = createTarXz(tempDir.resolve("tool.bin"), ["a": "b".bytes])
        def wrongContent = Files.write(tempDir.resolve("fake.tar.xz"), "not actually xz".bytes)

        expect:
        NormalizeArchive.isConvertibleArchive(conventionallyNamed)
        NormalizeArchive.isConvertibleArchive(oddlyNamed)
        !NormalizeArchive.isConvertibleArchive(wrongContent)
    }

    def "recognizes 7z content by its magic number alone, regardless of extension"() {
        given:
        def conventionallyNamed = createSevenZip(tempDir.resolve("tool.7z"), ["a": "b".bytes])
        def oddlyNamed = createSevenZip(tempDir.resolve("tool.bin"), ["a": "b".bytes])
        def wrongContent = Files.write(tempDir.resolve("fake.7z"), "not actually 7z".bytes)

        expect:
        NormalizeArchive.isConvertibleArchive(conventionallyNamed)
        NormalizeArchive.isConvertibleArchive(oddlyNamed)
        !NormalizeArchive.isConvertibleArchive(wrongContent)
    }

    def "does not treat a plain file or a nonexistent path as a convertible archive"() {
        expect:
        !NormalizeArchive.isConvertibleArchive(Files.write(tempDir.resolve("plain.bin"), "just bytes".bytes))
        !NormalizeArchive.isConvertibleArchive(tempDir.resolve("does-not-exist.tar.gz"))
    }

    def "converts a tar.gz archive into a zip with the same file entries and content"() {
        given:
        def source = createTarGz(tempDir.resolve("tool.tar.gz"), [
                "bin/tool"  : "binary content".bytes,
                "README.txt": "docs".bytes,
        ])
        def destination = tempDir.resolve("converted.zip")

        when:
        new NormalizeArchive().convertToZip(source, destination)

        then:
        readZipEntries(destination) == [
                "bin/tool"  : "binary content",
                "README.txt": "docs",
        ]
    }

    def "converts a tar.xz archive into a zip with the same file entries and content"() {
        given:
        def source = createTarXz(tempDir.resolve("tool.tar.xz"), [
                "bin/tool": "xz-compressed binary".bytes,
        ])
        def destination = tempDir.resolve("converted.zip")

        when:
        new NormalizeArchive().convertToZip(source, destination)

        then:
        readZipEntries(destination) == ["bin/tool": "xz-compressed binary"]
    }

    def "converts a 7z archive into a zip with the same file entries and content"() {
        given:
        def source = createSevenZip(tempDir.resolve("tool.7z"), [
                "bin/tool": "7z-compressed binary".bytes,
        ])
        def destination = tempDir.resolve("converted.zip")

        when:
        new NormalizeArchive().convertToZip(source, destination)

        then:
        readZipEntries(destination) == ["bin/tool": "7z-compressed binary"]
    }

    def "normalize converts a convertible archive, replacing its .tar.gz extension with .zip"() {
        given:
        def source = createTarGz(tempDir.resolve("tool.tar.gz"), ["bin/tool": "binary content".bytes])
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.binaryPath == tempDir.resolve("tool.zip")
        Files.exists(normalized.binaryPath)
        readZipEntries(normalized.binaryPath) == ["bin/tool": "binary content"]
    }

    def "normalize replaces a .tgz extension with .zip"() {
        given:
        def source = createTarGz(tempDir.resolve("tool.tgz"), ["bin/tool": "binary content".bytes])
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.binaryPath == tempDir.resolve("tool.zip")
    }

    def "normalize replaces a multi-dot versioned filename's .tar.gz extension with .zip, not just its last dot"() {
        given:
        def source = createTarGz(tempDir.resolve("node-v26.5.1-darwin-arm64.tar.gz"), ["bin/tool": "binary content".bytes])
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "nodejs", "26.5.1", "osx-aarch_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.binaryPath == tempDir.resolve("node-v26.5.1-darwin-arm64.zip")
    }

    def "normalize replaces a .tar.xz extension with .zip"() {
        given:
        def source = createTarXz(tempDir.resolve("tool.tar.xz"), ["bin/tool": "binary content".bytes])
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.binaryPath == tempDir.resolve("tool.zip")
    }

    def "normalize replaces a .7z extension with .zip"() {
        given:
        def source = createSevenZip(tempDir.resolve("tool.7z"), ["bin/tool": "binary content".bytes])
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.binaryPath == tempDir.resolve("tool.zip")
    }

    def "normalize falls back to appending .zip when the source has no recognized archive extension"() {
        given:
        def source = createSevenZip(tempDir.resolve("tool.bin"), ["bin/tool": "binary content".bytes])
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.binaryPath == tempDir.resolve("tool.bin.zip")
    }

    def "normalize passes through unchanged when the binary is not a convertible archive"() {
        given:
        def source = Files.write(tempDir.resolve("plain.bin"), "just bytes".bytes)
        def resolved = new ResolvedPackageBinary(source)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def normalized = new NormalizeArchive().normalizeToZip(pack, resolved)

        then:
        normalized.is(resolved)
        normalized.binaryPath == source
    }

    def "convertToZip throws IOException on a corrupt tar.gz archive"() {
        given:
        def source = Files.write(tempDir.resolve("corrupt.tar.gz"), "not gzip".bytes)
        def destination = tempDir.resolve("corrupt-gz.zip")

        when:
        new NormalizeArchive().convertToZip(source, destination)

        then:
        thrown(IOException)
    }

    def "convertToZip throws IOException on a truncated or corrupt tar.xz archive"() {
        given:
        byte[] badXz = [(byte) 0xFD, (byte) '7', (byte) 'z', (byte) 'X', (byte) 'Z', (byte) 0x00,
                        (byte) 0xFF, (byte) 0xFF] as byte[]
        def source = Files.write(tempDir.resolve("corrupt.tar.xz"), badXz)
        def destination = tempDir.resolve("corrupt-xz.zip")

        when:
        new NormalizeArchive().convertToZip(source, destination)

        then:
        thrown(IOException)
    }

    private static Path createTarGz(Path destination, Map<String, byte[]> entries) {
        new GZIPOutputStream(Files.newOutputStream(destination)).withCloseable { gzOut ->
            writeTarEntries(gzOut, entries)
        }
        destination
    }

    private static Path createTarXz(Path destination, Map<String, byte[]> entries) {
        new XZOutputStream(Files.newOutputStream(destination), new LZMA2Options()).withCloseable { xzOut ->
            writeTarEntries(xzOut, entries)
        }
        destination
    }

    private static void writeTarEntries(OutputStream out, Map<String, byte[]> entries) {
        new TarArchiveOutputStream(out).withCloseable { tarOut ->
            entries.each { name, content ->
                def entry = new TarArchiveEntry(name)
                entry.size = content.length
                tarOut.putArchiveEntry(entry)
                tarOut.write(content)
                tarOut.closeArchiveEntry()
            }
        }
    }

    private static Path createSevenZip(Path destination, Map<String, byte[]> entries) {
        new SevenZOutputFile(destination.toFile()).withCloseable { sevenZOut ->
            entries.each { name, content ->
                def entry = new SevenZArchiveEntry()
                entry.name = name
                entry.size = content.length
                sevenZOut.putArchiveEntry(entry)
                sevenZOut.write(content)
                sevenZOut.closeArchiveEntry()
            }
        }
        destination
    }

    private static Map<String, String> readZipEntries(Path zipPath) {
        new ZipFile(zipPath.toFile()).withCloseable { zipFile ->
            zipFile.entries().toList().collectEntries { entry ->
                [entry.name, zipFile.getInputStream(entry).text]
            }
        }
    }
}
