package org.example.service

import org.apache.maven.model.Build
import org.apache.maven.model.Model
import org.apache.maven.model.Resource
import org.apache.maven.model.io.xpp3.MavenXpp3Writer

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BinaryWrapperProject {
    String group
    /** Filesystem-unique project name — used for the source dir, resource key, and generated wrapper class. */
    String name
    /** The real Maven artifactId this project is published under — may differ from {@code name}. */
    String artifactId
    String version
    final Map<String, Path> resources = new HashMap<>()


    protected static void applyResource(Path projectRoot, String name, Path resourcePath) {
        if(!Files.exists(resourcePath)) {
            throw new IllegalArgumentException("cannot bundle resource $name as zip: File does not exist");
        }
        def destination = resourcesDir(projectRoot).resolve("${name}")
        Files.createDirectories(destination.parent)
        if(Files.isDirectory(resourcePath)) {
            createZip(resourcePath, destination)
        } else if (ArchiveConversionService.isConvertibleArchive(resourcePath)) {
            // tar.gz/tar.xz/7z aren't zip-format bytes, so BinaryWrapperMain.java's
            // zip-magic-number check wouldn't recognize them — convert to a real zip instead.
            new ArchiveConversionService().convertToZip(resourcePath, destination)
        } else {
            Files.copy(resourcePath, destination, StandardCopyOption.REPLACE_EXISTING)
            destination.toFile().setExecutable(true)
        }
    }

    protected void applyPOM(Path projectRoot) {
        def model = new Model()
        model.modelVersion = "4.0.0"
        model.groupId = group
        model.artifactId = artifactId
        model.version = version
        model.packaging = "jar"
        model.name = "Executable Resource Wrapper"

        def build = new Build()
        def resource = new Resource()
        resource.directory = resourcesDir(Paths.get('${basedir}')).toString()
        resource.filtering = false
        build.resources = [resource]

        model.build = build

        def pomFile = projectRoot.resolve("pom.xml")
        pomFile.toFile().withWriter('UTF-8') { writer ->
            new MavenXpp3Writer().write(writer, model)
        }
    }

    protected void applyEntrypoint(Path projectRoot) {
        def className = "${asClassName(name)}WrapperMain"
        def entrypointJavaFile = sourceMainDir(projectRoot).resolve("${className}.java")
        def resourceNames = resources.keySet().collect { "\"$it\""}.join(",\n")
        def mainTemplatedStr = getClass().classLoader.getResourceAsStream("BinaryWrapperMain.java").text
        Files.createDirectories(entrypointJavaFile.parent)
        entrypointJavaFile.toFile().createNewFile()
        entrypointJavaFile.text = mainTemplatedStr
                .replaceAll("%%%CLASS_NAME%%%", className)
                .replaceAll("%%%PACKAGE_GROUP%%%", group)
                .replaceAll("%%%PACKAGE_NAME%%%", name)
                .replaceAll("%%%PACKAGE_VERSION%%%", version)
                .replaceAll("%%%PACKAGED_RESOURCES_STRARRAY%%%", resourceNames)
    }

    def apply(Path projectRoot) {
        if(resources.size() == 0) {
            throw new IllegalArgumentException("There are no bundled resources")
        }
        resources.each {
            applyResource(projectRoot, it.key, it.value)
        }
        applyPOM(projectRoot)
        applyEntrypoint(projectRoot)
    }

    protected static Path resourcesDir(Path projectRoot) {
        projectRoot
                .resolve("src")
                .resolve("main")
                .resolve("resources")
    }

    protected Path sourceMainDir(Path projectRoot) {
        projectRoot
                .resolve("src")
                .resolve("main")
                .resolve("java")
                .resolve(group.split("\\.").collect { it }.join(File.separator))
    }


    protected static String asClassName(String str) {
        str.tokenize("-_.").collect { it.capitalize() }.join()
    }

    protected static void createZip(Path sourcePath, Path zipPath) {
        // Ensure output parent directories exist
        Files.createDirectories(zipPath.parent)

        // Open zip output stream using try-with-resources safely
        new ZipOutputStream(Files.newOutputStream(zipPath)).withCloseable { zipOut ->
            if (Files.isRegularFile(sourcePath)) {
                // Handle single file input
                zipOut.putNextEntry(new ZipEntry(sourcePath.fileName.toString()))
                Files.copy(sourcePath, zipOut)
                zipOut.closeEntry()
            } else if (Files.isDirectory(sourcePath)) {
                // Handle directory input (recursive walk)
                Files.walk(sourcePath).filter(path -> !Files.isDirectory(path)).each { path ->
                    String zipEntryName = sourcePath.relativize(path).toString().replace("\\", "/")
                    zipOut.putNextEntry(new ZipEntry(zipEntryName))
                    Files.copy(path, zipOut)
                    zipOut.closeEntry()
                }
            } else {
                throw new IllegalArgumentException("Source path does not exist: $sourcePath")
            }
        }
    }

}
