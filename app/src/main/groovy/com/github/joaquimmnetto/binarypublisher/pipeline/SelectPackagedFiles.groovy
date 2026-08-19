package com.github.joaquimmnetto.binarypublisher.pipeline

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
 * Applies a resolved variant's effective {@link PackagingSpec} (see {@code WorkItem}/
 * {@code ExpandPackageVariants} for how package-root vs. per-variant blocks are resolved to one
 * effective spec) to narrow down what ends up bundled into the jar. Sits between
 * {@code NormalizeArchive} and {@code CreateWrapperProject} in the packages pipeline, so it only
 * ever sees a plain file, an already-a-zip file, or a directory (a {@code path:} variant pointing
 * straight at one) — never a tar/xz/7z archive, since those are already normalized to zip by the
 * time this runs.
 *
 * Two mutually exclusive modes (validated at parse time, see {@link PackagingSpec}):
 * <ul>
 *   <li>{@code singleBinaryPattern} — find the first entry whose original path fully matches the
 *   regex, and use just its bytes as a standalone, executable resource (no zip at all). No match
 *   throws, caught by {@code PackagesPipeline.publishOne}'s per-item try/catch like any other
 *   per-item failure.</li>
 *   <li>{@code includePatterns}/{@code excludePatterns}/{@code ignoreBaseDir} — keep only entries
 *   surviving the exclude/include filters (checked against each entry's original path; exclude
 *   wins on overlap), rebuilding a new zip with those survivors, renamed to strip their leading
 *   path segment if {@code ignoreBaseDir} is set. Zero survivors throws, same as above.</li>
 * </ul>
 *
 * A plain (non-zip, non-directory) source has nothing to select from — packaging is a no-op there,
 * logged rather than failing, since there's only ever one thing it could possibly mean anyway.
 */
class SelectPackagedFiles {

    ResolvedPackageBinary select(ResolvedPackageBinary resolved) {
        PackagingSpec packaging = resolved.packaging
        if (!packaging) {
            return resolved
        }
        TaggedLogger logger = Logger.withTag("${resolved.group}:${resolved.artifactId}:${resolved.version}:${resolved.classifier}")
        if (Files.isDirectory(resolved.binaryPath)) {
            return selectFromDirectory(resolved, packaging, logger)
        }
        if (isZip(resolved.binaryPath)) {
            return selectFromZip(resolved, packaging, logger)
        }
        logger.verbose "${resolved.binaryPath} is a plain file — nothing for packaging config to select from, using as-is"
        return resolved
    }

    @MapConstructor
    protected static class Entry<T> {
        final String name = null
        final T entry = null
    }

    private static ResolvedPackageBinary selectFromDirectory(ResolvedPackageBinary resolved, PackagingSpec packaging,
                                                              TaggedLogger logger) {
        List<Entry<Path>> dirEntries = Files.walk(resolved.binaryPath)
                .filter(path -> !Files.isDirectory(path))
                .map { path -> new Entry<Path>(name: relativize(resolved.binaryPath, path), entry: path) }
//                .sorted { e, o -> e.entry.compareTo(o?.entry) }
                .toList()

        if (packaging.singleBinaryPattern) {
            def match = firstMatch(dirEntries, packaging.singleBinaryPattern).orElseThrow {
                new IllegalStateException("packaging.single_binary_pattern '${packaging.singleBinaryPattern}' " +
                        "matched no file under ${resolved.binaryPath}")
            } as Entry<Path>

            def destination = resolved.binaryPath.resolveSibling("${resolved.stagingName()}-single-binary")
            Files.createDirectories(destination.parent)
            Files.copy(match.entry, destination, StandardCopyOption.REPLACE_EXISTING)
            destination.toFile().setExecutable(true)
            logger.verbose "single_binary_pattern matched '${match.name}'; extracted as executable ${destination}"
            return resolved.cloneWithBinaryPath(destination)
        }

        List<Entry<Path>> filtered = filterEntries(dirEntries, packaging)
        if (filtered.isEmpty()) {
            throw new IllegalStateException(
                    "packaging config for ${resolved.stagingName()} left no surviving files under ${resolved.binaryPath}")
        }
        def destination = filteredZipDestination(resolved)
        Files.createDirectories(destination.parent)
        new ZipOutputStream(Files.newOutputStream(destination)).withCloseable { zipOut ->
            filtered.each { entry ->
                def path = packaging.ignoreBaseDir? stripBaseDir(entry.name) : entry.name
                zipOut.putNextEntry(new ZipEntry(path))
                Files.copy(entry.entry, zipOut)
                zipOut.closeEntry()
            }
        }
        logger.verbose "packaging config kept ${filtered.size()} of ${dirEntries.size()} file(s) into ${destination}"
        return resolved.cloneWithBinaryPath(destination)
    }

    private static ResolvedPackageBinary selectFromZip(ResolvedPackageBinary resolved, PackagingSpec packaging,
                                                        TaggedLogger logger) {
        new ZipFile(resolved.binaryPath.toFile()).withCloseable { zipFile ->
            List<Entry<ZipEntry>> entries = zipFile.entries().toList().stream()
                    .filter { !it.directory }
                    .map { entry -> new Entry(name: entry.name, entry: entry) }
                    .toList()

            if (packaging.singleBinaryPattern) {
                def singleBinEntry = firstMatch(entries, packaging.singleBinaryPattern).orElseThrow {
                    new IllegalStateException("packaging.single_binary_pattern '${packaging.singleBinaryPattern}' " +
                            "matched no entry in ${resolved.binaryPath}")
                } as Entry<ZipEntry>

                def destination = resolved.binaryPath.parent.resolve("${resolved.stagingName()}-single-binary")
                Files.createDirectories(destination.parent)
                zipFile.getInputStream(singleBinEntry.entry).withCloseable { is ->
                    Files.copy(is, destination, StandardCopyOption.REPLACE_EXISTING)
                }
                destination.toFile().setExecutable(true)
                logger.verbose "single_binary_pattern matched entry '${singleBinEntry.name}'; extracted as executable ${destination}"
                return resolved.cloneWithBinaryPath(destination)
            }

            List<Entry<ZipEntry>> filtered = filterEntries(entries, packaging)
            if (filtered.isEmpty()) {
                throw new IllegalStateException(
                        "packaging config for ${resolved.stagingName()} left no surviving entries in ${resolved.binaryPath}")
            }
            Path destination = filteredZipDestination(resolved)
            Files.createDirectories(destination.parent)
            new ZipOutputStream(Files.newOutputStream(destination)).withCloseable { zipOut ->
                filtered.each { entry ->
                    def srcZipEntry = entry.entry
                    def destZipPath = packaging.ignoreBaseDir? stripBaseDir(entry.name) : entry.name
                    zipOut.putNextEntry(new ZipEntry(destZipPath))
                    zipFile.getInputStream(srcZipEntry).withCloseable { it.transferTo(zipOut) }
                    zipOut.closeEntry()
                }
            }
            logger.verbose "packaging config kept ${filtered.size()} of ${entries.size()} entry(ies) into ${destination}"
            return resolved.cloneWithBinaryPath(destination)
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

    /** Strips an entry's leading path segment when {@code ignoreBaseDir} is set — a no-op for an
     * entry with no directory prefix at all. Never affects what patterns are matched against
     * (always the original, untouched name) — only what a surviving entry is renamed to. */
    private static String stripBaseDir(String name) {
        int slash = name.indexOf('/')
        slash < 0 ? name : name.substring(slash + 1)
    }


    private static Path filteredZipDestination(ResolvedPackageBinary resolved) {
        resolved.binaryPath.resolveSibling("${resolved.stagingName()}-packaged.zip")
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
