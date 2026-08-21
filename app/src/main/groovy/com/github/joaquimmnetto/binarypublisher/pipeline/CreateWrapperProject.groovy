package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import org.apache.maven.model.Build
import org.apache.maven.model.Model
import org.apache.maven.model.Resource
import org.apache.maven.model.io.xpp3.MavenXpp3Writer
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.domain.WrapperMavenProject
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Scaffolds a Maven-layout project on disk for one resolved variant: the binary itself under
 * src/main/resources, a generated pom.xml, and a generated wrapper entrypoint class under
 * src/main/java. Uses {@link ResolvedPackageBinary#stagingName} as its own filesystem-unique
 * identity (project dir, resource key, generated class name) — distinct from the real Maven
 * artifactId the project is published under, which the pom.xml declares instead.
 */
class CreateWrapperProject {

    private final Path stagingDir

    CreateWrapperProject(Path stagingDir) {
        this.stagingDir = stagingDir
    }

    static String asPackageName(String name) {
        if (!name?.trim()) {
            throw new IllegalArgumentException("package name cannot be blank")
        }
        String normalized = name.toLowerCase(Locale.ROOT)
                .replaceAll(/[^a-z0-9._]/, '.')
                .replaceAll(/\.+/, '.')
                .replaceAll(/^\.|\.$/, '')
        List<String> segments = normalized.split(/\./).findAll { it }.collect { sanitizePackageSegment(it) }
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("no valid Java package segments in: ${name}")
        }
        return segments.join('.')
    }

    private static String sanitizePackageSegment(String segment) {
        String cleaned = segment.replaceAll(/[^a-z0-9_]/, '_')
        if (cleaned.isEmpty()) {
            return '_'
        }
        if (cleaned[0].isNumber()) {
            cleaned = "_${cleaned}"
        }
        return cleaned
    }

    WrapperMavenProject crateMavenProject(PackageDescription pack, ResolvedPackageBinary resource) {
        def stagingName = pack.stagingName()
        Path projectDir = stagingDir.resolve(stagingName)
        TaggedLogger logger = Logger.withTag(pack)
        logger.verbose "Scaffolding project at ${projectDir} (name ${pack.artifactId})"

        cleanProjectDir(projectDir, logger)
        applyResource(stagingName, projectDir, resource.binaryPath, logger)
        Path pomPath = applyPom(projectDir, pack, logger)
        applyEntrypoint(projectDir, stagingName, pack, logger)

        return new WrapperMavenProject(projectDir, pomPath,
                pack.group, pack.artifactId, pack.version, pack.classifier,
                stagingName)
    }

    /**
     * Scaffolds the additive {@code universal} variant: one resource per bundled classifier,
     * named after that classifier's own {@link PackageDescription#stagingName()} so bundled
     * resources never collide, and an entrypoint (from {@code UniversalWrapperMain.java}) that
     * detects the host platform at consumer install time and installs the matching resource.
     * {@code pack.classifier} must be {@link PackageDescription#UNIVERSAL_CLASSIFIER}.
     */
    WrapperMavenProject crateUniversalMavenProject(PackageDescription pack, Map<String, ResolvedPackageBinary> resourcesByClassifier) {
        if (resourcesByClassifier.isEmpty()) {
            throw new IllegalArgumentException("universal variant needs at least one bundled classifier")
        }
        def stagingName = pack.stagingName()
        Path projectDir = stagingDir.resolve(stagingName)
        TaggedLogger logger = Logger.withTag(pack)
        logger.verbose "Scaffolding universal project at ${projectDir} bundling ${resourcesByClassifier.keySet().sort()}"

        cleanProjectDir(projectDir, logger)
        Map<String, String> resourceNameByClassifier = resourcesByClassifier.collectEntries { classifier, resolved ->
            String resourceName = new PackageDescription(pack.group, pack.artifactId, pack.version, classifier).stagingName()
            applyResource(resourceName, projectDir, resolved.binaryPath, logger)
            [(classifier): resourceName]
        }
        Path pomPath = applyPom(projectDir, pack, logger)
        applyUniversalEntrypoint(projectDir, stagingName, pack, resourceNameByClassifier, logger)

        return new WrapperMavenProject(projectDir, pomPath,
                pack.group, pack.artifactId, pack.version, pack.classifier,
                stagingName)
    }

    /**
     * Wipes a variant's staging directory before regenerating it, so a scaffold produced under an
     * older naming convention (e.g. a previous run's differently-named generated entrypoint class)
     * never lingers alongside the fresh one and gets compiled into the jar too — the same "clean
     * before rebuild" convention {@link CompileAndJarProject#compile} already applies to its own
     * target/ output directory.
     */
    private static void cleanProjectDir(Path projectDir, TaggedLogger logger) {
        if (projectDir.toFile().deleteDir()) {
            logger.verbose "Deleted previous existing ${projectDir} directory"
        }
    }

    private static void applyResource(String resourceName, Path projectDir, Path resourcePath, TaggedLogger logger) {
        if (!Files.exists(resourcePath)) {
            throw new IllegalArgumentException("cannot bundle resource $resourceName: file does not exist")
        }
        Path destination = resourcesDir(projectDir).resolve(resourceName)
        Files.createDirectories(destination.parent)
        if (Files.isDirectory(resourcePath)) {
            logger.verbose "Bundling directory resource ${resourcePath} as zipped ${destination}"
            createZip(resourcePath, destination)
        } else {
            logger.verbose "Bundling file resource ${resourcePath} as ${destination}"
            Files.copy(resourcePath, destination, StandardCopyOption.REPLACE_EXISTING)
            destination.toFile().setExecutable(true)
        }
    }

    private static Path applyPom(Path projectDir, PackageDescription pack, TaggedLogger logger) {
        def model = new Model()
        model.modelVersion = "4.0.0"
        model.groupId = pack.group
        model.artifactId = pack.artifactId
        model.version = pack.version
        model.packaging = "jar"
        model.name = "Executable Resource Wrapper"

        def build = new Build()
        def resource = new Resource()
        resource.directory = resourcesDir(Paths.get('${basedir}')).toString()
        resource.filtering = false
        build.resources = [resource]
        model.build = build

        Path pomPath = projectDir.resolve("pom.xml")
        pomPath.toFile().withWriter('UTF-8') { writer ->
            new MavenXpp3Writer().write(writer, model)
        }
        logger.verbose "Generated pom.xml at ${pomPath}"
        return pomPath
    }

    private static void applyEntrypoint(Path projectDir, String stagingName, PackageDescription pack,
                                         TaggedLogger logger) {
        String className = "${asClassName(pack.artifactId)}JarInstaller"
        String packageName = asPackageName("${pack.group}.${pack.artifactId}")
        Path entrypointJavaFile = sourceMainDir(projectDir, packageName).resolve("${className}.java")
        String mainTemplatedStr = CreateWrapperProject.classLoader.getResourceAsStream("BinaryWrapperMain.java").text
        Files.createDirectories(entrypointJavaFile.parent)
        entrypointJavaFile.toFile().createNewFile()
        entrypointJavaFile.text = mainTemplatedStr
                .replaceAll("%%%CLASS_NAME%%%", className)
                .replaceAll("%%%JAVA_PACKAGE_NAME%%%", packageName)
                .replaceAll("%%%PACKAGE_GROUP%%%", pack.group)
                .replaceAll("%%%PACKAGE_NAME%%%", stagingName)
                .replaceAll("%%%PACKAGE_VERSION%%%", pack.version)
                .replaceAll("%%%PACKAGE_CLASSIFIER%%%", pack.classifier ?: "none")
                .replaceAll("%%%PACKAGED_RESOURCES_STRARRAY%%%", "\"${stagingName}\"")
        logger.verbose "Generated wrapper class ${className} at ${entrypointJavaFile}"
    }

    private static void applyUniversalEntrypoint(Path projectDir, String stagingName, PackageDescription pack,
                                                  Map<String, String> resourceNameByClassifier, TaggedLogger logger) {
        String className = "${asClassName(pack.artifactId)}UniversalJarInstaller"
        String packageName = asPackageName("${pack.group}.${pack.artifactId}")
        Path entrypointJavaFile = sourceMainDir(projectDir, packageName).resolve("${className}.java")
        String mainTemplatedStr = CreateWrapperProject.classLoader.getResourceAsStream("UniversalWrapperMain.java").text
        Files.createDirectories(entrypointJavaFile.parent)
        entrypointJavaFile.toFile().createNewFile()
        String mapEntries = resourceNameByClassifier.collect { classifier, resourceName ->
            "        PACKAGED_RESOURCES.put(\"${classifier}\", \"${resourceName}\");"
        }.join("\n")
        entrypointJavaFile.text = mainTemplatedStr
                .replaceAll("%%%CLASS_NAME%%%", className)
                .replaceAll("%%%JAVA_PACKAGE_NAME%%%", packageName)
                .replaceAll("%%%PACKAGE_GROUP%%%", pack.group)
                .replaceAll("%%%PACKAGE_NAME%%%", stagingName)
                .replaceAll("%%%PACKAGE_VERSION%%%", pack.version)
                .replaceAll("%%%PACKAGE_CLASSIFIER%%%", pack.classifier)
                .replace("%%%PACKAGED_RESOURCES_MAP_ENTRIES%%%", mapEntries)
        logger.verbose "Generated universal wrapper class ${className} at ${entrypointJavaFile}"
    }

    private static Path resourcesDir(Path projectDir) {
        projectDir.resolve("src").resolve("main").resolve("resources")
    }

    private static Path sourceMainDir(Path projectDir, String packageName) {
        projectDir.resolve("src").resolve("main").resolve("java")
                .resolve(packageName.replace('.', File.separator))
    }

    private static String asClassName(String str) {
        str.tokenize("-_.").collect { it.capitalize() }.join()
    }

    /** Only ever called for a directory resource — a single file is copied as-is by applyResource. */
    private static void createZip(Path sourcePath, Path zipPath) {
        Files.createDirectories(zipPath.parent)
        new ZipOutputStream(Files.newOutputStream(zipPath)).withCloseable { zipOut ->
            Files.walk(sourcePath).filter(path -> !Files.isDirectory(path)).each { path ->
                String zipEntryName = sourcePath.relativize(path).toString().replace("\\", "/")
                zipOut.putNextEntry(new ZipEntry(zipEntryName))
                Files.copy(path, zipOut)
                zipOut.closeEntry()
            }
        }
    }
}
