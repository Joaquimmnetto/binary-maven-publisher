package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger
import groovy.transform.MapConstructor

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.regex.Pattern
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Applies a resolved variant's effective {@link PackagingSpec} to narrow down what ends up bundled
 * into the jar. Sits between {@code NormalizeArchive} and {@code CreateWrapperProject}.
 */
class SelectPackagedFiles {

    private final Logger logger

    SelectPackagedFiles(Logger logger = null) {
        this.logger = logger ?: new Logger()
    }

    ResolvedPackageBinary select(PackageDescription pack, ResolvedPackageBinary resolved) {
        PackagingSpec packaging = resolved.packaging
        if (!packaging) {
            return resolved
        }
        TaggedLogger log = logger.withTag(pack)
        def binaryPath = resolved.binaryPath
        def stagingName = pack.stagingName()
        if (Files.isDirectory(resolved.binaryPath)) {
            def filteredZip = selectFromDirectory(binaryPath, stagingName, packaging, log)
            return resolved.withBinaryPath(filteredZip)
        }
        if (isZip(resolved.binaryPath)) {
            def filteredZip = selectFromZip(binaryPath, stagingName, packaging, log)
            return resolved.withBinaryPath(filteredZip)
        }
        log.verbose "${resolved.binaryPath} is a plain file — nothing for packaging config to select from, using as-is"
        return resolved
    }

    @MapConstructor
    protected static class Entry<T> {
        final String name = null
        final T entry = null
    }

    private static Path selectFromDirectory(Path binaryPath, String stagingName, PackagingSpec packaging,
                                            TaggedLogger logger) {
        List<Entry<Path>> dirEntries = Files.walk(binaryPath)
                .filter(path -> !Files.isDirectory(path))
                .map { path -> new Entry<Path>(name: relativize(binaryPath, path), entry: path) }
                .toList()

        if (packaging.singleBinaryPattern) {
            def match = firstMatch(dirEntries, packaging.singleBinaryPattern).orElseThrow {
                new IllegalStateException("packaging.single_binary_pattern '${packaging.singleBinaryPattern}' " +
                        "matched no file under ${binaryPath}")
            } as Entry<Path>

            def destination = binaryPath.resolveSibling("${stagingName}-single-binary")
            Files.createDirectories(destination.parent)
            Files.copy(match.entry, destination, StandardCopyOption.REPLACE_EXISTING)
            destination.toFile().setExecutable(true)
            logger.verbose "single_binary_pattern matched '${match.name}'; extracted as executable ${destination}"
            return destination
        }

        def filtered = filterEntries(dirEntries, packaging) as List<Entry<Path>>
        if (filtered.isEmpty()) {
            throw new IllegalStateException(
                    "packaging config for ${stagingName} left no surviving files under ${binaryPath}")
        }
        def destination = binaryPath.resolveSibling("${stagingName}-packaged.zip")
        Files.createDirectories(destination.parent)
        new ZipOutputStream(Files.newOutputStream(destination)).withCloseable { zipOut ->
            filtered.each { entry ->
                def path = packaging.ignoreBaseDir ? stripBaseDir(entry.name) : entry.name
                zipOut.putNextEntry(new ZipEntry(path))
                Files.copy(entry.entry, zipOut)
                zipOut.closeEntry()
            }
        }
        logger.verbose "packaging config kept ${filtered.size()} of ${dirEntries.size()} file(s) into ${destination}"
        return destination
    }

    private static Path selectFromZip(Path binaryPath, String stagingName, PackagingSpec packaging,
                                      TaggedLogger logger) {
        new ZipFile(binaryPath.toFile()).withCloseable { zipFile ->
            List<Entry<ZipEntry>> entries = zipFile.entries().toList().stream()
                    .filter { !it.directory }
                    .map { entry -> new Entry<ZipEntry>(name: entry.name, entry: entry) }
                    .toList()

            if (packaging.singleBinaryPattern) {
                def singleBinEntry = firstMatch(entries, packaging.singleBinaryPattern).orElseThrow {
                    new IllegalStateException("packaging.single_binary_pattern '${packaging.singleBinaryPattern}' " +
                            "matched no entry in ${binaryPath}")
                } as Entry<ZipEntry>

                def destination = binaryPath.resolveSibling("$stagingName-single-binary")
                Files.createDirectories(destination.parent)
                zipFile.getInputStream(singleBinEntry.entry).withCloseable { is ->
                    Files.copy(is, destination, StandardCopyOption.REPLACE_EXISTING)
                }
                destination.toFile().setExecutable(true)
                logger.verbose "single_binary_pattern matched entry '${singleBinEntry.name}'; extracted as executable ${destination}"
                return destination
            }

            def filtered = filterEntries(entries, packaging) as List<Entry<ZipEntry>>
            if (filtered.isEmpty()) {
                throw new IllegalStateException(
                        "packaging config for ${stagingName} left no surviving entries in ${binaryPath}")
            }
            Path destination = binaryPath.resolveSibling("${stagingName}-packaged.zip")
            Files.createDirectories(destination.parent)
            new ZipOutputStream(Files.newOutputStream(destination)).withCloseable { zipOut ->
                filtered.each { entry ->
                    def srcZipEntry = entry.entry
                    def destZipPath = packaging.ignoreBaseDir ? stripBaseDir(entry.name) : entry.name
                    zipOut.putNextEntry(new ZipEntry(destZipPath))
                    zipFile.getInputStream(srcZipEntry).withCloseable { it.transferTo(zipOut) }
                    zipOut.closeEntry()
                }
            }
            logger.verbose "packaging config kept ${filtered.size()} of ${entries.size()} entry(ies) into ${destination}"
            return destination
        }
    }

    private static String relativize(Path base, Path path) {
        base.relativize(path).toString().replace("\\", "/")
    }

    private static Optional<Entry> firstMatch(List<Entry> entries, String pattern) {
        Pattern compiled = Pattern.compile(pattern)
        return entries.stream().filter { compiled.matcher(it.name?.toString()).matches() }.findFirst()
    }

    private static List<Entry> filterEntries(List<Entry> entries, PackagingSpec packaging) {
        List<Pattern> excludePatterns = packaging.excludePatterns.collect { Pattern.compile(it) }
        List<Pattern> includePatterns = packaging.includePatterns.collect { Pattern.compile(it) }
        return entries.findAll { entry ->
            String name = entry.name as String
            if (excludePatterns.any { it.matcher(name).matches() }) {
                return false
            }
            includePatterns.isEmpty() || includePatterns.any { it.matcher(name).matches() }
        }
    }

    private static String stripBaseDir(String name) {
        int slash = name.indexOf('/')
        slash < 0 ? name : name.substring(slash + 1)
    }

    private static boolean isZip(Path source) {
        if (!Files.isRegularFile(source)) {
            return false
        }
        byte[] header = new byte[4]
        int read = Files.newInputStream(source).withCloseable { it.readNBytes(header, 0, header.length) }
        read == 4 && header[0] == (byte) 0x50 && header[1] == (byte) 0x4B &&
                header[2] == (byte) 0x03 && header[3] == (byte) 0x04
    }
}
