package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary;
import com.github.joaquimmnetto.binarypublisher.domain.WrapperMavenProject;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;
import org.apache.maven.model.Build;
import org.apache.maven.model.Model;
import org.apache.maven.model.Resource;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Scaffolds a Maven-layout project on disk for one resolved variant (or the additive
 * {@code universal} variant).
 */
public class CreateWrapperProject {

    private final Path stagingDir;
    private final Logger logger;

    public CreateWrapperProject(Path stagingDir) {
        this(stagingDir, null);
    }

    public CreateWrapperProject(Path stagingDir, Logger logger) {
        this.stagingDir = stagingDir;
        this.logger = logger != null ? logger : new Logger();
    }

    public static String asPackageName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("package name cannot be blank");
        }
        String normalized = name.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9._]", ".")
                .replaceAll("\\.+", ".")
                .replaceAll("^\\.|\\.$", "");
        List<String> segments = new ArrayList<>();
        for (String segment : normalized.split("\\.")) {
            if (!segment.isEmpty()) {
                segments.add(sanitizePackageSegment(segment));
            }
        }
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("no valid Java package segments in: " + name);
        }
        return String.join(".", segments);
    }

    private static String sanitizePackageSegment(String segment) {
        String cleaned = segment.replaceAll("[^a-z0-9_]", "_");
        if (cleaned.isEmpty()) {
            return "_";
        }
        if (Character.isDigit(cleaned.charAt(0))) {
            cleaned = "_" + cleaned;
        }
        return cleaned;
    }

    public WrapperMavenProject createMavenProject(PackageDescription pack, ResolvedPackageBinary resource)
            throws IOException {
        String stagingName = pack.stagingName();
        Path projectDir = stagingDir.resolve(stagingName);
        TaggedLogger log = logger.withTag(pack);
        log.verbose("Scaffolding project at " + projectDir + " (name " + pack.artifactId() + ")");

        cleanProjectDir(projectDir, log);
        applyResource(stagingName, projectDir, resource.binaryPath(), log);
        Path pomPath = applyPom(projectDir, pack, log);
        applyEntrypoint(projectDir, stagingName, pack, log);

        return new WrapperMavenProject(projectDir, pomPath,
                pack.group(), pack.artifactId(), pack.version(), pack.classifier(), stagingName);
    }

    public WrapperMavenProject createUniversalMavenProject(PackageDescription pack,
                                                           Map<String, ResolvedPackageBinary> resourcesByClassifier)
            throws IOException {
        if (resourcesByClassifier.isEmpty()) {
            throw new IllegalArgumentException("universal variant needs at least one bundled classifier");
        }
        String stagingName = pack.stagingName();
        Path projectDir = stagingDir.resolve(stagingName);
        TaggedLogger log = logger.withTag(pack);
        log.verbose("Scaffolding universal project at " + projectDir + " bundling "
                + resourcesByClassifier.keySet().stream().sorted().toList());

        cleanProjectDir(projectDir, log);
        Map<String, String> resourceNameByClassifier = new LinkedHashMap<>();
        for (Map.Entry<String, ResolvedPackageBinary> entry : resourcesByClassifier.entrySet()) {
            String classifier = entry.getKey();
            String resourceName = new PackageDescription(pack.group(), pack.artifactId(), pack.version(), classifier)
                    .stagingName();
            applyResource(resourceName, projectDir, entry.getValue().binaryPath(), log);
            resourceNameByClassifier.put(classifier, resourceName);
        }
        Path pomPath = applyPom(projectDir, pack, log);
        applyUniversalEntrypoint(projectDir, stagingName, pack, resourceNameByClassifier, log);

        return new WrapperMavenProject(projectDir, pomPath,
                pack.group(), pack.artifactId(), pack.version(), pack.classifier(), stagingName);
    }

    private static void cleanProjectDir(Path projectDir, TaggedLogger log) throws IOException {
        if (deleteRecursively(projectDir)) {
            log.verbose("Deleted previous existing " + projectDir + " directory");
        }
    }

    static boolean deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return false;
        }
        List<Path> toDelete;
        try (Stream<Path> walk = Files.walk(dir)) {
            toDelete = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : toDelete) {
            Files.deleteIfExists(path);
        }
        return true;
    }

    private static void applyResource(String resourceName, Path projectDir, Path resourcePath, TaggedLogger log)
            throws IOException {
        if (!Files.exists(resourcePath)) {
            throw new IllegalArgumentException("cannot bundle resource " + resourceName + ": file does not exist");
        }
        Path destination = resourcesDir(projectDir).resolve(resourceName);
        Files.createDirectories(destination.getParent());
        if (Files.isDirectory(resourcePath)) {
            log.verbose("Bundling directory resource " + resourcePath + " as zipped " + destination);
            createZip(resourcePath, destination);
        } else {
            log.verbose("Bundling file resource " + resourcePath + " as " + destination);
            Files.copy(resourcePath, destination, StandardCopyOption.REPLACE_EXISTING);
            destination.toFile().setExecutable(true);
        }
    }

    private static Path applyPom(Path projectDir, PackageDescription pack, TaggedLogger log) throws IOException {
        Model model = new Model();
        model.setModelVersion("4.0.0");
        model.setGroupId(pack.group());
        model.setArtifactId(pack.artifactId());
        model.setVersion(pack.version());
        model.setPackaging("jar");
        model.setName("Executable Resource Wrapper");

        Build build = new Build();
        Resource resource = new Resource();
        resource.setDirectory(resourcesDir(Paths.get("${basedir}")).toString());
        resource.setFiltering(false);
        build.setResources(List.of(resource));
        model.setBuild(build);

        Path pomPath = projectDir.resolve("pom.xml");
        try (Writer writer = Files.newBufferedWriter(pomPath, StandardCharsets.UTF_8)) {
            new MavenXpp3Writer().write(writer, model);
        }
        log.verbose("Generated pom.xml at " + pomPath);
        return pomPath;
    }

    private static void applyEntrypoint(Path projectDir, String stagingName, PackageDescription pack,
                                        TaggedLogger log) throws IOException {
        String className = asClassName(pack.artifactId()) + "JarInstaller";
        String packageName = asPackageName(pack.group() + "." + pack.artifactId());
        Path entrypointJavaFile = sourceMainDir(projectDir, packageName).resolve(className + ".java");
        String template = readTemplate("BinaryWrapperMain.java");
        Files.createDirectories(entrypointJavaFile.getParent());
        String content = template
                .replace("%%%CLASS_NAME%%%", className)
                .replace("%%%JAVA_PACKAGE_NAME%%%", packageName)
                .replace("%%%PACKAGE_GROUP%%%", pack.group())
                .replace("%%%PACKAGE_NAME%%%", stagingName)
                .replace("%%%PACKAGE_VERSION%%%", pack.version())
                .replace("%%%PACKAGE_CLASSIFIER%%%",
                        pack.classifier() != null && !pack.classifier().isEmpty() ? pack.classifier() : "none")
                .replace("%%%PACKAGED_RESOURCES_STRARRAY%%%", "\"" + stagingName + "\"");
        Files.writeString(entrypointJavaFile, content, StandardCharsets.UTF_8);
        log.verbose("Generated wrapper class " + className + " at " + entrypointJavaFile);
    }

    private static void applyUniversalEntrypoint(Path projectDir, String stagingName, PackageDescription pack,
                                                 Map<String, String> resourceNameByClassifier, TaggedLogger log)
            throws IOException {
        String className = asClassName(pack.artifactId()) + "UniversalJarInstaller";
        String packageName = asPackageName(pack.group() + "." + pack.artifactId());
        Path entrypointJavaFile = sourceMainDir(projectDir, packageName).resolve(className + ".java");
        String template = readTemplate("UniversalWrapperMain.java");
        Files.createDirectories(entrypointJavaFile.getParent());
        List<String> mapLines = new ArrayList<>(resourceNameByClassifier.size());
        for (Map.Entry<String, String> entry : resourceNameByClassifier.entrySet()) {
            mapLines.add("        PACKAGED_RESOURCES.put(\"" + entry.getKey() + "\", \"" + entry.getValue() + "\");");
        }
        String content = template
                .replace("%%%CLASS_NAME%%%", className)
                .replace("%%%JAVA_PACKAGE_NAME%%%", packageName)
                .replace("%%%PACKAGE_GROUP%%%", pack.group())
                .replace("%%%PACKAGE_NAME%%%", stagingName)
                .replace("%%%PACKAGE_VERSION%%%", pack.version())
                .replace("%%%PACKAGE_CLASSIFIER%%%", pack.classifier())
                .replace("%%%PACKAGED_RESOURCES_MAP_ENTRIES%%%", String.join("\n", mapLines));
        Files.writeString(entrypointJavaFile, content, StandardCharsets.UTF_8);
        log.verbose("Generated universal wrapper class " + className + " at " + entrypointJavaFile);
    }

    private static String readTemplate(String resourceName) throws IOException {
        try (InputStream is = CreateWrapperProject.class.getClassLoader().getResourceAsStream(resourceName)) {
            if (is == null) {
                throw new IllegalStateException("Missing template resource on classpath: " + resourceName);
            }
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path resourcesDir(Path projectDir) {
        return projectDir.resolve("src").resolve("main").resolve("resources");
    }

    private static Path sourceMainDir(Path projectDir, String packageName) {
        return projectDir.resolve("src").resolve("main").resolve("java")
                .resolve(packageName.replace('.', File.separatorChar));
    }

    private static String asClassName(String str) {
        StringBuilder sb = new StringBuilder();
        for (String token : str.split("[-_.]+")) {
            if (!token.isEmpty()) {
                sb.append(Character.toUpperCase(token.charAt(0)));
                if (token.length() > 1) {
                    sb.append(token.substring(1));
                }
            }
        }
        return sb.toString();
    }

    private static void createZip(Path sourcePath, Path zipPath) throws IOException {
        Files.createDirectories(zipPath.getParent());
        List<Path> files;
        try (Stream<Path> walk = Files.walk(sourcePath)) {
            files = walk.filter(path -> !Files.isDirectory(path)).toList();
        }
        try (ZipOutputStream zipOut = new ZipOutputStream(Files.newOutputStream(zipPath))) {
            for (Path path : files) {
                String zipEntryName = sourcePath.relativize(path).toString().replace("\\", "/");
                zipOut.putNextEntry(new ZipEntry(zipEntryName));
                Files.copy(path, zipOut);
                zipOut.closeEntry();
            }
        }
    }
}
