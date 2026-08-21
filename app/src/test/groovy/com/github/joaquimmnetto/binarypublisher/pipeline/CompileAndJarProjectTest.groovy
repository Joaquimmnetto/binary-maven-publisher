package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

class CompileAndJarProjectTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path sourceDir

    def "compiles a scaffolded project and jars it at target/<stagingName>-<version>.jar"() {
        given:
        def binaryPath = Files.write(sourceDir.resolve("mytool"), "#!/bin/sh\necho hi\n".bytes)
        def resolved = new ResolvedPackageBinary(binaryPath)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")
        def project = new CreateWrapperProject(stagingDir).crateMavenProject(pack, resolved)

        when:
        def builtJar = new CompileAndJarProject().compile(project)

        then:
        builtJar.jarPath == project.projectDir.resolve("target/mytool-linux-x86_64-1.0.0.jar")
        builtJar.pomPath == project.pomPath
        builtJar.group == "com.example"
        builtJar.artifactId == "mytool"
        builtJar.version == "1.0.0"
        builtJar.classifier == "linux-x86_64"
        Files.exists(builtJar.jarPath)

        new JarFile(builtJar.jarPath.toFile()).withCloseable { jar ->
            jar.getEntry("mytool-linux-x86_64-1.0.0") != null
            jar.getEntry("com/example/mytool/MytoolLinuxX8664100JarInstaller.class") != null
        }
    }

    def "deletes any stale jar left over in target/ before writing the new one"() {
        given:
        def binaryPath = Files.write(sourceDir.resolve("mytool"), "#!/bin/sh\necho hi\n".bytes)
        def resolved = new ResolvedPackageBinary(binaryPath)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", "linux-x86_64")
        def project = new CreateWrapperProject(stagingDir).crateMavenProject(pack, resolved)
        def target = Files.createDirectories(project.projectDir.resolve("target"))
        def staleJar = Files.write(target.resolve("stale-0.0.1.jar"), "not a real jar".bytes)

        when:
        new CompileAndJarProject().compile(project)

        then:
        !Files.exists(staleJar)
    }
}
