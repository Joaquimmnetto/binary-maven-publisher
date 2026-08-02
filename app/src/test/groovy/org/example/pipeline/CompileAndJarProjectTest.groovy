package org.example.pipeline

import org.example.domain.ResolvedPackageBinary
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
        def resolved = new ResolvedPackageBinary(binaryPath, "com.example", "mytool", "1.0.0", "linux-x64")
        def project = new ScaffoldWrapperProject(stagingDir).scaffold(resolved)

        when:
        def builtJar = new CompileAndJarProject().compile(project)

        then:
        builtJar.jarPath == project.projectDir.resolve("target/mytool-linux-x64-1.0.0.jar")
        builtJar.pomPath == project.pomPath
        builtJar.group == "com.example"
        builtJar.artifactId == "mytool"
        builtJar.version == "1.0.0"
        builtJar.classifier == "linux-x64"
        Files.exists(builtJar.jarPath)

        new JarFile(builtJar.jarPath.toFile()).withCloseable { jar ->
            jar.getEntry("mytool-linux-x64-1.0.0") != null
            jar.getEntry("com/example/MytoolLinuxX64100WrapperMain.class") != null
        }
    }

    def "deletes any stale jar left over in target/ before writing the new one"() {
        given:
        def binaryPath = Files.write(sourceDir.resolve("mytool"), "#!/bin/sh\necho hi\n".bytes)
        def resolved = new ResolvedPackageBinary(binaryPath, "com.example", "mytool", "1.0.0", "linux-x64")
        def project = new ScaffoldWrapperProject(stagingDir).scaffold(resolved)
        def target = Files.createDirectories(project.projectDir.resolve("target"))
        def staleJar = Files.write(target.resolve("stale-0.0.1.jar"), "not a real jar".bytes)

        when:
        new CompileAndJarProject().compile(project)

        then:
        !Files.exists(staleJar)
    }
}
