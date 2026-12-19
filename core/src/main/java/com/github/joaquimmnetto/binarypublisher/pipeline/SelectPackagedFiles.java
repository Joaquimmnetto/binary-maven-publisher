package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec;
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Applies a resolved variant's effective {@link PackagingSpec} to narrow down what ends up bundled
 * into the jar.
 */
public class SelectPackagedFiles {

    private final Logger logger;

    public SelectPackagedFiles() {
        this(null);
    }

    public SelectPackagedFiles(Logger logger) {
        this.logger = logger != null ? logger : new Logger();
    }

    public ResolvedPackageBinary select(PackageDescription pack, ResolvedPackageBinary resolved) throws IOException {
        PackagingSpec packaging = resolved.packaging();
        if (packaging == null) {
            return resolved;
        }
        TaggedLogger log = logger.withTag(pack);
        Path binaryPath = resolved.binaryPath();
        String stagingName = pack.stagingName();
        if (Files.isDirectory(binaryPath)) {
            Path filteredZip = selectFromDirectory(binaryPath, stagingName, packaging, log);
            return resolved.withBinaryPath(filteredZip);
        }
        if (isZip(binaryPath)) {
            Path filteredZip = selectFromZip(binaryPath, stagingName, packaging, log);
            return resolved.withBinaryPath(filteredZip);
        }
        log.verbose(binaryPath + " is a plain file — nothing for packaging config to select from, using as-is");
        return resolved;
    }

    protected record Entry<T>(String name, T entry) {
    }

    private static Path selectFromDirectory(Path binaryPath, String stagingName, PackagingSpec packaging,
                                            TaggedLogger log) throws IOException {
        List<Entry<Path>> dirEntries = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(binaryPath)) {
            for (Path path : walk.filter(p -> !Files.isDirectory(p)).toList()) {
                dirEntries.add(new Entry<>(relativize(binaryPath, path), path));
            }
        }

        if (packaging.singleBinaryPattern() != null && !packaging.singleBinaryPattern().isEmpty()) {
            Entry<Path> match = firstMatch(dirEntries, packaging.singleBinaryPattern())
                    .orElseThrow(() -> new IllegalStateException(
                            "packaging.single_binary_pattern '" + packaging.singleBinaryPattern()
                                    + "' matched no file under " + binaryPath));

            Path destination = binaryPath.resolveSibling(stagingName + "-single-binary");
            Files.createDirectories(destination.getParent());
            Files.copy(match.entry(), destination, StandardCopyOption.REPLACE_EXISTING);
            destination.toFile().setExecutable(true);
            log.verbose("single_binary_pattern matched '" + match.name() + "'; extracted as executable " + destination);
            return destination;
        }

        List<Entry<Path>> filtered = filterEntries(dirEntries, packaging);
        if (filtered.isEmpty()) {
            throw new IllegalStateException(
                    "packaging config for " + stagingName + " left no surviving files under " + binaryPath);
        }
        Path destination = binaryPath.resolveSibling(stagingName + "-packaged.zip");
        Files.createDirectories(destination.getParent());
        try (ZipOutputStream zipOut = new ZipOutputStream(Files.newOutputStream(destination))) {
            for (Entry<Path> entry : filtered) {
                String path = packaging.ignoreBaseDir() ? stripBaseDir(entry.name()) : entry.name();
                zipOut.putNextEntry(new ZipEntry(path));
                Files.copy(entry.entry(), zipOut);
                zipOut.closeEntry();
            }
        }
        log.verbose("packaging config kept " + filtered.size() + " of " + dirEntries.size() + " file(s) into " + destination);
        return destination;
    }

    private static Path selectFromZip(Path binaryPath, String stagingName, PackagingSpec packaging,
                                      TaggedLogger log) throws IOException {
        try (ZipFile zipFile = new ZipFile(binaryPath.toFile())) {
            List<Entry<ZipEntry>> entries = new ArrayList<>();
            for (ZipEntry entry : Collections.list(zipFile.entries())) {
                if (!entry.isDirectory()) {
                    entries.add(new Entry<>(entry.getName(), entry));
                }
            }

            if (packaging.singleBinaryPattern() != null && !packaging.singleBinaryPattern().isEmpty()) {
                Entry<ZipEntry> singleBinEntry = firstMatch(entries, packaging.singleBinaryPattern())
                        .orElseThrow(() -> new IllegalStateException(
                                "packaging.single_binary_pattern '" + packaging.singleBinaryPattern()
                                        + "' matched no entry in " + binaryPath));

                Path destination = binaryPath.resolveSibling(stagingName + "-single-binary");
                Files.createDirectories(destination.getParent());
                try (InputStream is = zipFile.getInputStream(singleBinEntry.entry())) {
                    Files.copy(is, destination, StandardCopyOption.REPLACE_EXISTING);
                }
                destination.toFile().setExecutable(true);
                log.verbose("single_binary_pattern matched entry '" + singleBinEntry.name()
                        + "'; extracted as executable " + destination);
                return destination;
            }

            List<Entry<ZipEntry>> filtered = filterEntries(entries, packaging);
            if (filtered.isEmpty()) {
                throw new IllegalStateException(
                        "packaging config for " + stagingName + " left no surviving entries in " + binaryPath);
            }
            Path destination = binaryPath.resolveSibling(stagingName + "-packaged.zip");
            Files.createDirectories(destination.getParent());
            try (ZipOutputStream zipOut = new ZipOutputStream(Files.newOutputStream(destination))) {
                for (Entry<ZipEntry> entry : filtered) {
                    String destZipPath = packaging.ignoreBaseDir() ? stripBaseDir(entry.name()) : entry.name();
                    zipOut.putNextEntry(new ZipEntry(destZipPath));
                    try (InputStream is = zipFile.getInputStream(entry.entry())) {
                        is.transferTo(zipOut);
                    }
                    zipOut.closeEntry();
                }
            }
            log.verbose("packaging config kept " + filtered.size() + " of " + entries.size() + " entry(ies) into " + destination);
            return destination;
        }
    }

    private static String relativize(Path base, Path path) {
        return base.relativize(path).toString().replace("\\", "/");
    }

    private static <T> Optional<Entry<T>> firstMatch(List<Entry<T>> entries, String pattern) {
        Pattern compiled = Pattern.compile(pattern);
        return entries.stream().filter(e -> compiled.matcher(e.name()).matches()).findFirst();
    }

    private static <T> List<Entry<T>> filterEntries(List<Entry<T>> entries, PackagingSpec packaging) {
        List<Pattern> excludePatterns = packaging.excludePatterns().stream().map(Pattern::compile).toList();
        List<Pattern> includePatterns = packaging.includePatterns().stream().map(Pattern::compile).toList();
        List<Entry<T>> survivors = new ArrayList<>();
        for (Entry<T> entry : entries) {
            String name = entry.name();
            if (excludePatterns.stream().anyMatch(p -> p.matcher(name).matches())) {
                continue;
            }
            if (includePatterns.isEmpty() || includePatterns.stream().anyMatch(p -> p.matcher(name).matches())) {
                survivors.add(entry);
            }
        }
        return survivors;
    }

    private static String stripBaseDir(String name) {
        int slash = name.indexOf('/');
        return slash < 0 ? name : name.substring(slash + 1);
    }

    private static boolean isZip(Path source) throws IOException {
        if (!Files.isRegularFile(source)) {
            return false;
        }
        byte[] header = new byte[4];
        int read;
        try (InputStream is = Files.newInputStream(source)) {
            read = is.readNBytes(header, 0, header.length);
        }
        return read == 4 && header[0] == (byte) 0x50 && header[1] == (byte) 0x4B
                && header[2] == (byte) 0x03 && header[3] == (byte) 0x04;
    }
}
