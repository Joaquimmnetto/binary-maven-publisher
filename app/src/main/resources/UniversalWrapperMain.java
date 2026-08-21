package %%%JAVA_PACKAGE_NAME%%%;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class %%%CLASS_NAME%%% {

    public static final String PACKAGE_GROUP = "%%%PACKAGE_GROUP%%%";
    public static final String PACKAGE_NAME = "%%%PACKAGE_NAME%%%";
    public static final String PACKAGE_VERSION = "%%%PACKAGE_VERSION%%%";
    public static final String PACKAGE_CLASSIFIER = "%%%PACKAGE_CLASSIFIER%%%";

    /** classifier ("<os>-<arch>") -> bundled resource name. */
    public static final Map<String, String> PACKAGED_RESOURCES = new HashMap<>();
    static {
%%%PACKAGED_RESOURCES_MAP_ENTRIES%%%
    }

    public void install(Path destination) throws IOException {
        String classifier = detectedClassifier();
        String resource = PACKAGED_RESOURCES.get(classifier);
        if (resource == null) {
            throw new IllegalStateException("No bundled binary for this platform (" + classifier
                    + "). Bundled platforms: " + PACKAGED_RESOURCES.keySet());
        }
        installResource(destination, resource);
    }

    /** Bundled resources sit at the jar root, so the lookup has to be absolute. */
    private InputStream openResource(String resource) throws IOException {
        String path = resource.startsWith("/") ? resource : "/" + resource;
        InputStream stream = getClass().getResourceAsStream(path);
        if (stream == null) {
            throw new IllegalArgumentException("Cannot find resource named: " + resource);
        }
        return stream;
    }

    public boolean isFolderResource(String resource) throws IOException {
        // Directories are bundled as zips; plain files are bundled as-is.
        try (var resourceStream = openResource(resource)) {
            return isZipFile(resourceStream);
        }
    }

    public void installResource(Path destination, String resource) throws IOException {
        if(isFolderResource(resource)) {
            try (var zipResource = openResource(resource)) {
                Files.createDirectories(destination);
                extractZipFile(destination, zipResource);
            }
        } else {
            try (var resIs = openResource(resource)) {
                Files.copy(resIs, destination);
                destination.toFile().setExecutable(true);
            }
        }
    }

    /** Consumes the first four bytes — callers pass a stream they are about to discard. */
    protected boolean isZipFile(InputStream is) throws IOException {
        byte[] b = is.readNBytes(4);
        return b.length == 4 && b[0] == 0x50 && b[1] == 0x4B && b[2] == 0x03 && b[3] == 0x04;
    }

    protected void extractZipFile(Path destDir, InputStream zipStream) throws IOException {
        try (ZipInputStream zipIn = new ZipInputStream(zipStream)) {
            ZipEntry entry;
            while ((entry = zipIn.getNextEntry()) != null) {
                Path filePath = destDir.resolve(entry.getName());

                // Security check: prevent Zip Slip vulnerability
                if (!filePath.normalize().startsWith(destDir.normalize())) {
                    throw new SecurityException("Bad zip entry: " + entry.getName());
                }

                if (entry.isDirectory()) {
                    Files.createDirectories(filePath);
                } else {
                    if (filePath.getParent() != null) {
                        Files.createDirectories(filePath.getParent());
                    }
                    Files.copy(zipIn, filePath, StandardCopyOption.REPLACE_EXISTING);
                }
                zipIn.closeEntry();
            }
        }
    }

    /**
     * Detects this JVM's host platform as a "<os>-<arch>" classifier, matching the plain
     * (non-release-suffixed) classifiers this tool publishes. Ported from
     * VariantBinary.normalizeOs/normalizeArch (Groovy, build-time) — kept in sync manually, since
     * this class runs standalone, at consumer install time, with no dependency on the build.
     */
    static String detectedClassifier() {
        return detectedOs() + "-" + detectedArch();
    }

    static String detectedOs() {
        String value = normalizeToken(System.getProperty("os.name"));
        if (value.startsWith("linux")) {
            return "linux";
        }
        if (value.startsWith("mac") || value.startsWith("osx")) {
            return "osx";
        }
        if (value.startsWith("windows")) {
            return "windows";
        }
        if (value.startsWith("freebsd")) {
            return "freebsd";
        }
        return "unknown";
    }

    static String detectedArch() {
        String value = normalizeToken(System.getProperty("os.arch"));
        if (value.equals("arm64")) {
            return "aarch_64";
        }
        if (value.matches("x8664|amd64|ia32e|em64t|x64")) {
            return "x86_64";
        }
        if (value.matches("x8632|x86|i[3-6]86|ia32|x32")) {
            return "x86_32";
        }
        if (value.equals("aarch64")) {
            return "aarch_64";
        }
        if (value.equals("riscv64")) {
            return "riscv64";
        }
        return "unknown";
    }

    private static String normalizeToken(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "");
    }
}
