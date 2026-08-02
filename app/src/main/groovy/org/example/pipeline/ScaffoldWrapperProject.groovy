package org.example.pipeline

import org.apache.maven.model.Build
import org.apache.maven.model.Model
import org.apache.maven.model.Resource
import org.apache.maven.model.io.xpp3.MavenXpp3Writer
import org.example.domain.ResolvedPackageBinary
import org.example.domain.ScaffoldedProject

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
class ScaffoldWrapperProject {

    private final Path stagingDir

    ScaffoldWrapperProject(Path stagingDir) {
        this.stagingDir = stagingDir
    }

    ScaffoldedProject scaffold(ResolvedPackageBinary resolved) {
        String stagingName = resolved.stagingName()
        Path projectDir = stagingDir.resolve(stagingName)

        applyResource(projectDir, stagingName, resolved.binaryPath)
        Path pomPath = applyPom(projectDir, resolved)
        applyEntrypoint(projectDir, stagingName, resolved)

        new ScaffoldedProject(projectDir, pomPath, resolved.group, resolved.artifactId, resolved.version,
                resolved.classifier, stagingName)
    }

    private static void applyResource(Path projectDir, String resourceName, Path resourcePath) {
        if (!Files.exists(resourcePath)) {
            throw new IllegalArgumentException("cannot bundle resource $resourceName: file does not exist")
        }
        Path destination = resourcesDir(projectDir).resolve(resourceName)
        Files.createDirectories(destination.parent)
        if (Files.isDirectory(resourcePath)) {
            createZip(resourcePath, destination)
        } else {
            Files.copy(resourcePath, destination, StandardCopyOption.REPLACE_EXISTING)
            destination.toFile().setExecutable(true)
        }
    }

    private static Path applyPom(Path projectDir, ResolvedPackageBinary resolved) {
        def model = new Model()
        model.modelVersion = "4.0.0"
        model.groupId = resolved.group
        model.artifactId = resolved.artifactId
        model.version = resolved.version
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
        pomPath
    }

    private static void applyEntrypoint(Path projectDir, String stagingName, ResolvedPackageBinary resolved) {
        String className = "${asClassName(stagingName)}WrapperMain"
        Path entrypointJavaFile = sourceMainDir(projectDir, resolved.group).resolve("${className}.java")
        String mainTemplatedStr = ScaffoldWrapperProject.classLoader.getResourceAsStream("BinaryWrapperMain.java").text
        Files.createDirectories(entrypointJavaFile.parent)
        entrypointJavaFile.toFile().createNewFile()
        entrypointJavaFile.text = mainTemplatedStr
                .replaceAll("%%%CLASS_NAME%%%", className)
                .replaceAll("%%%PACKAGE_GROUP%%%", resolved.group)
                .replaceAll("%%%PACKAGE_NAME%%%", stagingName)
                .replaceAll("%%%PACKAGE_VERSION%%%", resolved.version)
                .replaceAll("%%%PACKAGED_RESOURCES_STRARRAY%%%", "\"${stagingName}\"")
    }

    private static Path resourcesDir(Path projectDir) {
        projectDir.resolve("src").resolve("main").resolve("resources")
    }

    private static Path sourceMainDir(Path projectDir, String group) {
        projectDir.resolve("src").resolve("main").resolve("java")
                .resolve(group.split("\\.").collect { it }.join(File.separator))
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
