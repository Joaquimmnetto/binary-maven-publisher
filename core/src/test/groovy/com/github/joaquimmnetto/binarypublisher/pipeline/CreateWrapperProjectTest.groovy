package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class CreateWrapperProjectTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path sourceDir

    def "scaffolds a single-file binary as a plain copied resource under its staging name"() {
        given:
        def binaryPath = Files.write(sourceDir.resolve("mytool"), "#!/bin/sh\necho hi\n".bytes)
        def resolved = new ResolvedPackageBinary(binaryPath)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        def project = new CreateWrapperProject(stagingDir).createMavenProject(pack, resolved)

        then:
        project.projectDir == stagingDir.resolve("mytool-linux-x86_64-1.0.0")
        project.pomPath == project.projectDir.resolve("pom.xml")
        project.group == "com.example"
        project.artifactId == "mytool"
        project.version == "1.0.0"
        project.classifier == "linux-x86_64"
        project.stagingName == "mytool-linux-x86_64-1.0.0"

        Files.exists(project.pomPath)
        Files.exists(project.projectDir.resolve("src/main/resources/mytool-linux-x86_64-1.0.0"))
        Files.exists(project.projectDir.resolve(
                "src/main/java/com/example/mytool/MytoolJarInstaller.java"))
        def generated = project.projectDir.resolve(
                "src/main/java/com/example/mytool/MytoolJarInstaller.java").text
        generated.contains("package com.example.mytool;")

        // The generated pom must declare the real (plain) Maven artifactId, not the
        // classifier-suffixed staging name — Gradle's module metadata validation rejects a
        // mismatch here even though Maven's own resolver doesn't care.
        project.pomPath.text.contains("<artifactId>mytool</artifactId>")
        !project.pomPath.text.contains("<artifactId>mytool-linux-x86_64</artifactId>")
    }

    def "substitutes none for PACKAGE_CLASSIFIER when the classifier is empty"() {
        given:
        def binaryPath = Files.write(sourceDir.resolve("mytool"), "#!/bin/sh\necho hi\n".bytes)
        def resolved = new ResolvedPackageBinary(binaryPath)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "")

        when:
        def project = new CreateWrapperProject(stagingDir).createMavenProject(pack, resolved)

        then:
        def generated = project.projectDir.resolve(
                "src/main/java/com/example/mytool/MytoolJarInstaller.java").text
        generated.contains('public static final String PACKAGE_CLASSIFIER = "none";')
    }

    def "scaffolds a directory binary as a zipped resource"() {
        given:
        def toolDir = Files.createDirectories(sourceDir.resolve("mytooldir-dir"))
        Files.write(toolDir.resolve("bin.sh"), "echo hi".bytes)
        def resolved = new ResolvedPackageBinary(toolDir)
        def pack = new PackageDescription("com.example", "mytooldir", "2.0.0", "windows-x86_64")

        when:
        def project = new CreateWrapperProject(stagingDir).createMavenProject(pack, resolved)

        then:
        Files.exists(project.projectDir.resolve("src/main/resources/mytooldir-windows-x86_64-2.0.0"))
        !Files.isDirectory(project.projectDir.resolve("src/main/resources/mytooldir-windows-x86_64-2.0.0"))
    }

    def "fails fast when the resolved binary does not exist on disk"() {
        given:
        def resolved = new ResolvedPackageBinary(sourceDir.resolve("missing"))
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        new CreateWrapperProject(stagingDir).createMavenProject(pack, resolved)

        then:
        thrown(IllegalArgumentException)
    }

    def "scaffolds a universal variant bundling one resource per classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("mytool-linux"), "linux".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("mytool-windows"), "windows".bytes)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", PackageDescription.UNIVERSAL_CLASSIFIER)
        def resourcesByClassifier = [
                "linux-x86_64"  : new ResolvedPackageBinary(linuxBinary),
                "windows-x86_64": new ResolvedPackageBinary(windowsBinary),
        ]

        when:
        def project = new CreateWrapperProject(stagingDir).createUniversalMavenProject(pack, resourcesByClassifier)

        then:
        project.projectDir == stagingDir.resolve("mytool-universal-1.0.0")
        project.classifier == PackageDescription.UNIVERSAL_CLASSIFIER

        Files.exists(project.projectDir.resolve("src/main/resources/mytool-linux-x86_64-1.0.0"))
        Files.exists(project.projectDir.resolve("src/main/resources/mytool-windows-x86_64-1.0.0"))

        def generated = project.projectDir.resolve(
                "src/main/java/com/example/mytool/MytoolUniversalJarInstaller.java").text
        generated.contains('PACKAGED_RESOURCES.put("linux-x86_64", "mytool-linux-x86_64-1.0.0");')
        generated.contains('PACKAGED_RESOURCES.put("windows-x86_64", "mytool-windows-x86_64-1.0.0");')

        // The pom still declares the plain (non-universal-suffixed) real Maven artifactId.
        project.pomPath.text.contains("<artifactId>mytool</artifactId>")
    }

    def "fails fast when the universal variant has no bundled classifiers"() {
        given:
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", PackageDescription.UNIVERSAL_CLASSIFIER)

        when:
        new CreateWrapperProject(stagingDir).createUniversalMavenProject(pack, [:])

        then:
        thrown(IllegalArgumentException)
    }

    def "asPackageName normalizes group and artifactId into a valid Java package"() {
        expect:
        CreateWrapperProject.asPackageName(input) == expected

        where:
        input                              | expected
        "com.example.mytool"               | "com.example.mytool"
        "COM.Example.My-Tool"              | "com.example.my.tool"
        "com.joaquimmnetto.binaries:ccache" | "com.joaquimmnetto.binaries.ccache"
        "bad..segments"                    | "bad.segments"
        "123numeric"                       | "_123numeric"
    }
}
