package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class SelectPackagedFilesTest extends Specification {

    @TempDir
    Path tempDir

    def "passes through unchanged when the resolved binary has no packaging config"() {
        given:
        def source = Files.write(tempDir.resolve("plain.bin"), "just bytes".bytes)
        def resolved = new ResolvedPackageBinary(source, "com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        result.is(resolved)
    }

    def "passes through unchanged when the source is a plain file, even if packaging is configured"() {
        given:
        def source = Files.write(tempDir.resolve("plain.bin"), "just bytes".bytes)
        def packaging = new PackagingSpec(".*/ccache")
        def resolved = new ResolvedPackageBinary(source, "com.example", "mytool", "1.0.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        result.is(resolved)
    }

    def "single_binary_pattern extracts the first matching entry from a zip source as an executable file"() {
        given:
        def zip = createZip(tempDir.resolve("ccache.zip"), [
                "ccache-4.4.0/ccache"    : "binary content",
                "ccache-4.4.0/README.md" : "docs",
        ])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "ccache", "4.4.0", "linux-x86_64",
                new PackagingSpec(".*/ccache"))

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        !Files.isDirectory(result.binaryPath)
        result.binaryPath.toString() == "${zip.parent}/ccache-linux-x86_64-4.4.0-single-binary"
        new String(Files.readAllBytes(result.binaryPath)) == "binary content"
        Files.isExecutable(result.binaryPath)
    }

    def "single_binary_pattern extracts the first matching file from a directory source as an executable file"() {
        given:
        def dir = tempDir.resolve("ccache-dir")
        writeFile(dir.resolve("ccache-4.4.0/ccache"), "binary content")
        writeFile(dir.resolve("ccache-4.4.0/README.md"), "docs")
        def resolved = new ResolvedPackageBinary(dir, "com.example", "ccache", "4.4.0", "linux-x86_64",
                new PackagingSpec(".*/ccache"))

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        !Files.isDirectory(result.binaryPath)
        new String(Files.readAllBytes(result.binaryPath)) == "binary content"
        Files.isExecutable(result.binaryPath)
    }

    def "single_binary_pattern throws when no entry matches, in a zip source"() {
        given:
        def zip = createZip(tempDir.resolve("ccache.zip"), ["ccache-4.4.0/README.md": "docs"])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "ccache", "4.4.0", "linux-x86_64",
                new PackagingSpec(".*/ccache"))

        when:
        new SelectPackagedFiles().select(resolved)

        then:
        thrown(IllegalStateException)
    }

    def "single_binary_pattern throws when no file matches, in a directory source"() {
        given:
        def dir = tempDir.resolve("ccache-dir")
        writeFile(dir.resolve("ccache-4.4.0/README.md"), "docs")
        def resolved = new ResolvedPackageBinary(dir, "com.example", "ccache", "4.4.0", "linux-x86_64",
                new PackagingSpec(".*/ccache"))

        when:
        new SelectPackagedFiles().select(resolved)

        then:
        thrown(IllegalStateException)
    }

    def "include_pattern keeps only matching entries in the rebuilt zip"() {
        given:
        def zip = createZip(tempDir.resolve("tool.zip"), [
                "bin/tool.bin": "bin content",
                "bin/tool.exe": "exe content",
                "README.md"   : "docs",
        ])
        def packaging = new PackagingSpec(null, false, ['.*\\.bin$'], [])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "tool", "1.0.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        readZipEntries(result.binaryPath) == ["bin/tool.bin": "bin content"]
    }

    def "exclude_pattern drops matching entries, keeping everything else"() {
        given:
        def zip = createZip(tempDir.resolve("tool.zip"), [
                "bin/tool.bin": "bin content",
                "bin/tool.exe": "exe content",
                "README.md"   : "docs",
        ])
        def packaging = new PackagingSpec(null, false, [], ['.*\\.exe$'])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "tool", "1.0.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        readZipEntries(result.binaryPath) == [
                "bin/tool.bin": "bin content",
                "README.md"   : "docs",
        ]
    }

    def "exclude_pattern wins over include_pattern when both match the same entry"() {
        given:
        def zip = createZip(tempDir.resolve("tool.zip"), [
                "bin/tool.bin": "bin content",
                "bin/tool.exe": "exe content",
        ])
        // both patterns match "bin/tool.exe" — exclude must win
        def packaging = new PackagingSpec(null, false, ['bin/tool\\..*'], ['.*\\.exe$'])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "tool", "1.0.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        readZipEntries(result.binaryPath) == ["bin/tool.bin": "bin content"]
    }

    def "an entry surviving the filter matches if ANY pattern in its list matches"() {
        given:
        def zip = createZip(tempDir.resolve("tool.zip"), [
                "bin/tool.bin": "bin content",
                "bin/tool.dll": "dll content",
                "README.md"   : "docs",
        ])
        def packaging = new PackagingSpec(null, false, ['.*\\.bin$', '.*\\.dll$'], [])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "tool", "1.0.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        readZipEntries(result.binaryPath) == [
                "bin/tool.bin": "bin content",
                "bin/tool.dll": "dll content",
        ]
    }

    def "ignore_base_dir strips the leading path segment from surviving entries, without changing what patterns match against"() {
        given:
        def zip = createZip(tempDir.resolve("ccache.zip"), [
                "ccache-4.4.0/bin/tool.bin": "bin content",
                "ccache-4.4.0/bin/tool.exe": "exe content",
        ])
        // The pattern only matches because it includes the base dir prefix — proof matching still
        // happens against the original, un-stripped path even though ignoreBaseDir is set.
        def packaging = new PackagingSpec(null, true, ['ccache-4\\.4\\.0/bin/.*\\.bin$'], [])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "ccache", "4.4.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        readZipEntries(result.binaryPath) == ["bin/tool.bin": "bin content"]
    }

    def "ignore_base_dir alone (no include/exclude) keeps every entry, just flattening the base dir"() {
        given:
        def zip = createZip(tempDir.resolve("ccache.zip"), [
                "ccache-4.4.0/ccache"   : "binary",
                "ccache-4.4.0/README.md": "docs",
        ])
        def packaging = new PackagingSpec(null, true, [], [])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "ccache", "4.4.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        readZipEntries(result.binaryPath) == [
                "ccache"   : "binary",
                "README.md": "docs",
        ]
    }

    def "throws when include/exclude filtering leaves zero surviving entries"() {
        given:
        def zip = createZip(tempDir.resolve("tool.zip"), ["README.md": "docs"])
        def packaging = new PackagingSpec(null, false, ['.*\\.bin$'], [])
        def resolved = new ResolvedPackageBinary(zip, "com.example", "tool", "1.0.0", "linux-x86_64", packaging)

        when:
        new SelectPackagedFiles().select(resolved)

        then:
        thrown(IllegalStateException)
    }

    def "filters a directory source the same way as a zip source"() {
        given:
        def dir = tempDir.resolve("tool-dir")
        writeFile(dir.resolve("bin/tool.bin"), "bin content")
        writeFile(dir.resolve("bin/tool.exe"), "exe content")
        def packaging = new PackagingSpec(null, false, ['.*\\.bin$'], [])
        def resolved = new ResolvedPackageBinary(dir, "com.example", "tool", "1.0.0", "linux-x86_64", packaging)

        when:
        def result = new SelectPackagedFiles().select(resolved)

        then:
        !Files.isDirectory(result.binaryPath)
        readZipEntries(result.binaryPath) == ["bin/tool.bin": "bin content"]
    }

    private static Path createZip(Path destination, Map<String, String> entries) {
        new ZipOutputStream(Files.newOutputStream(destination)).withCloseable { zipOut ->
            entries.each { name, content ->
                zipOut.putNextEntry(new ZipEntry(name))
                zipOut.write(content.bytes)
                zipOut.closeEntry()
            }
        }
        destination
    }

    private static void writeFile(Path path, String content) {
        Files.createDirectories(path.parent)
        Files.write(path, content.bytes)
    }

    private static Map<String, String> readZipEntries(Path zipPath) {
        new ZipFile(zipPath.toFile()).withCloseable { zipFile ->
            zipFile.entries().toList().collectEntries { entry ->
                [entry.name, zipFile.getInputStream(entry).text]
            }
        }
    }
}
