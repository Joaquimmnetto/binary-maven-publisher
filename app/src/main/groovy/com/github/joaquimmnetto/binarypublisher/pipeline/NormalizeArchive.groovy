package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import org.tukaani.xz.XZInputStream

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Normalizes a resolved variant's binary into a genuine zip if it's a compressed archive (tar.gz,
 * tar.xz, 7z), so that BinaryWrapperMain.java's zip-magic-number check — the only signal it uses
 * to decide whether to extract a bundled resource or install it as a plain executable — recognizes
 * it. Anything else (a plain file, a directory, or an already-zipped file) passes through
 * unchanged. Sits between fetch and scaffold in the packages pipeline.
 *
 * Detection is by real file-content signature (commons-compress's own {@code matches(byte[],
 * int)} detectors) for xz and 7z, since both have an unambiguous magic number regardless of
 * filename. gzip's magic number alone is ambiguous — a .gz file is just as often a single
 * compressed file as a tar archive — so a tar.gz/tgz match additionally requires the
 * conventional file extension.
 */
class NormalizeArchive {

    private static final List<String> TAR_GZ_EXTENSIONS = [".tar.gz", ".tgz"]
    private static final List<String> KNOWN_ARCHIVE_EXTENSIONS = [".tar.gz", ".tar.xz", ".tgz", ".txz", ".7z"]
    private static final int SIGNATURE_SIZE = 12

    /** Converts {@code resolved}'s archive artifact to zip if it's a convertible archive
     * (tgz, txz, 7z); passes it through otherwise. */
    ResolvedPackageBinary normalizeToZip(PackageDescription pack, ResolvedPackageBinary resolved) {
        def logger = Logger.withTag(pack)
        if (!isConvertibleArchive(resolved.binaryPath)) {
            logger.verbose "${resolved.binaryPath} is not a convertible archive, using as-is"
            return resolved
        }
        Path destination = resolved.binaryPath.resolveSibling(zipFileName(resolved.binaryPath.fileName.toString()))
        logger.verbose "Converting archive ${resolved.binaryPath} to ${destination}"
        convertToZip(resolved.binaryPath, destination)
        return resolved.withBinaryPath(destination)
    }

    /**
     * Names the converted zip after the source, replacing a recognized archive extension
     * (checked case-insensitively) with {@code .zip} rather than appending onto it — so
     * {@code node-v26.5.1-darwin-arm64.tar.gz} converts to {@code ...darwin-arm64.zip}, not
     * {@code ...darwin-arm64.tar.gz.zip}. xz/7z detection doesn't require any particular
     * extension (see class doc), so a source with no recognized suffix falls back to appending
     * {@code .zip} onto its full name rather than guessing where an extension might be.
     */
    private static String zipFileName(String fileName) {
        String lower = fileName.toLowerCase()
        String matched = KNOWN_ARCHIVE_EXTENSIONS.find { lower.endsWith(it) }
        String baseName = matched ? fileName.substring(0, fileName.length() - matched.length()) : fileName
        "${baseName}.zip"
    }

    static boolean isConvertibleArchive(Path source) {
        isTarGz(source) || isXz(source) || isSevenZip(source)
    }

    static void convertToZip(Path source, Path destination) {
        Files.createDirectories(destination.parent)
        new ZipOutputStream(Files.newOutputStream(destination)).withCloseable { zipOut ->
            if (isSevenZip(source)) {
                writeSevenZipEntries(source, zipOut)
            } else {
                writeTarEntries(source, zipOut)
            }
        }
    }

    private static void writeTarEntries(Path source, ZipOutputStream zipOut) {
        openTarInput(source).withCloseable { tarIn ->
            TarArchiveEntry entry
            while ((entry = tarIn.nextEntry) != null) {
                if (entry.isFile()) {
                    zipOut.putNextEntry(new ZipEntry(entry.name))
                    tarIn.transferTo(zipOut)
                    zipOut.closeEntry()
                }
            }
        }
    }

    private static TarArchiveInputStream openTarInput(Path source) {
        InputStream raw = Files.newInputStream(source)
        InputStream decompressed = isXz(source) ? new XZInputStream(raw) : new GZIPInputStream(raw)
        new TarArchiveInputStream(decompressed)
    }

    private static void writeSevenZipEntries(Path source, ZipOutputStream zipOut) {
        new SevenZFile(source.toFile()).withCloseable { sevenZFile ->
            def entry
            while ((entry = sevenZFile.nextEntry) != null) {
                if (!entry.directory) {
                    zipOut.putNextEntry(new ZipEntry(entry.name))
                    // SevenZFile isn't an InputStream — it exposes read() directly for the
                    // entry getNextEntry() just advanced to, so no transferTo() shortcut here.
                    byte[] buffer = new byte[8192]
                    int read
                    while ((read = sevenZFile.read(buffer)) != -1) {
                        zipOut.write(buffer, 0, read)
                    }
                    zipOut.closeEntry()
                }
            }
        }
    }

    private static boolean isTarGz(Path source) {
        hasExtension(source, TAR_GZ_EXTENSIONS) &&
                matchesSignature(source) { header, length -> GzipCompressorInputStream.matches(header, length) }
    }

    private static boolean isXz(Path source) {
        matchesSignature(source) { header, length -> XZCompressorInputStream.matches(header, length) }
    }

    private static boolean isSevenZip(Path source) {
        matchesSignature(source) { header, length -> SevenZFile.matches(header, length) }
    }

    private static boolean hasExtension(Path source, List<String> extensions) {
        String name = source.fileName.toString().toLowerCase()
        extensions.any { name.endsWith(it) }
    }

    private static boolean matchesSignature(Path source, Closure<Boolean> matches) {
        if (!Files.isRegularFile(source)) {
            return false
        }
        byte[] header = new byte[SIGNATURE_SIZE]
        int read = Files.newInputStream(source).withCloseable { it.readNBytes(header, 0, header.length) }
        read > 0 && matches(header, read)
    }
}
