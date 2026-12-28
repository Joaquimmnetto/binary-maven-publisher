package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.tukaani.xz.XZInputStream;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Normalizes a resolved variant's binary into a genuine zip if it's a compressed archive (tar.gz,
 * tar.xz, 7z).
 */
public class NormalizeArchive {

    private static final List<String> TAR_GZ_EXTENSIONS = List.of(".tar.gz", ".tgz");
    private static final List<String> KNOWN_ARCHIVE_EXTENSIONS = List.of(".tar.gz", ".tar.xz", ".tgz", ".txz", ".7z");
    private static final int SIGNATURE_SIZE = 12;

    private final Logger logger;

    public NormalizeArchive() {
        this(null);
    }

    public NormalizeArchive(Logger logger) {
        this.logger = logger != null ? logger : new Logger();
    }

    public ResolvedPackageBinary normalizeToZip(PackageDescription pack, ResolvedPackageBinary resolved)
            throws IOException {
        TaggedLogger log = logger.withTag(pack);
        if (!isConvertibleArchive(resolved.binaryPath())) {
            log.verbose(resolved.binaryPath() + " is not a convertible archive, using as-is");
            return resolved;
        }
        Path destination = resolved.binaryPath()
                .resolveSibling(zipFileName(resolved.binaryPath().getFileName().toString()));
        log.verbose("Converting archive " + resolved.binaryPath() + " to " + destination);
        convertToZip(resolved.binaryPath(), destination);
        return resolved.withBinaryPath(destination);
    }

    private static String zipFileName(String fileName) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        String matched = null;
        for (String ext : KNOWN_ARCHIVE_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                matched = ext;
                break;
            }
        }
        String baseName = matched != null ? fileName.substring(0, fileName.length() - matched.length()) : fileName;
        return baseName + ".zip";
    }

    public static boolean isConvertibleArchive(Path source) throws IOException {
        return isTarGz(source) || isXz(source) || isSevenZip(source);
    }

    public static void convertToZip(Path source, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        try (ZipOutputStream zipOut = new ZipOutputStream(Files.newOutputStream(destination))) {
            if (isSevenZip(source)) {
                writeSevenZipEntries(source, zipOut);
            } else {
                writeTarEntries(source, zipOut);
            }
        }
    }

    private static void writeTarEntries(Path source, ZipOutputStream zipOut) throws IOException {
        try (TarArchiveInputStream tarIn = openTarInput(source)) {
            TarArchiveEntry entry;
            while ((entry = tarIn.getNextEntry()) != null) {
                if (entry.isFile()) {
                    zipOut.putNextEntry(new ZipEntry(entry.getName()));
                    tarIn.transferTo(zipOut);
                    zipOut.closeEntry();
                }
            }
        }
    }

    private static TarArchiveInputStream openTarInput(Path source) throws IOException {
        boolean xz = isXz(source);
        InputStream raw = Files.newInputStream(source);
        try {
            InputStream decompressed = xz ? new XZInputStream(raw) : new GZIPInputStream(raw);
            return new TarArchiveInputStream(decompressed);
        } catch (IOException | RuntimeException e) {
            try {
                raw.close();
            } catch (IOException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }
    }

    private static void writeSevenZipEntries(Path source, ZipOutputStream zipOut) throws IOException {
        try (SevenZFile sevenZFile = SevenZFile.builder().setFile(source.toFile()).get()) {
            SevenZArchiveEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = sevenZFile.getNextEntry()) != null) {
                if (!entry.isDirectory()) {
                    zipOut.putNextEntry(new ZipEntry(entry.getName()));
                    int read;
                    while ((read = sevenZFile.read(buffer)) != -1) {
                        zipOut.write(buffer, 0, read);
                    }
                    zipOut.closeEntry();
                }
            }
        }
    }

    private static boolean isTarGz(Path source) throws IOException {
        return hasExtension(source, TAR_GZ_EXTENSIONS)
                && matchesSignature(source, GzipCompressorInputStream::matches);
    }

    private static boolean isXz(Path source) throws IOException {
        return matchesSignature(source, XZCompressorInputStream::matches);
    }

    private static boolean isSevenZip(Path source) throws IOException {
        return matchesSignature(source, SevenZFile::matches);
    }

    private static boolean hasExtension(Path source, List<String> extensions) {
        String name = source.getFileName().toString().toLowerCase(Locale.ROOT);
        for (String ext : extensions) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesSignature(Path source, BiPredicate<byte[], Integer> matcher) throws IOException {
        if (!Files.isRegularFile(source)) {
            return false;
        }
        byte[] header = new byte[SIGNATURE_SIZE];
        int read;
        try (InputStream is = Files.newInputStream(source)) {
            read = is.readNBytes(header, 0, header.length);
        }
        return read > 0 && matcher.test(header, read);
    }
}
