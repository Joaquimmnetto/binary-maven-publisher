package org.example

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class Main {
    static void main(String[] args) {
        if (args.length < 3) {
            println "Usage: groovy Main.groovy <path-to-binary> <full-package-name> <package-version> [local-maven-repo-path]"
            System.exit(1)
        }

        Path binaryPath = Path.of(args[0])
        if (!Files.exists(binaryPath)) {
            println "Error: Binary file not found at -> ${binaryPath}"
            System.exit(1)
        }
        String fullName = args[1]
        def parts = fullName.split("\\.")
        String artifactName = parts[-1]
        String artifactGroup = parts[0..-1].join(".")
        String artifactVersion = args[2]
        Path localRepoOverride = args.length >= 4 ? Path.of(args[3]) : null

        def project = new BinaryWrapperProject().with {
            it.name = artifactName
            it.group = artifactGroup
            it.version = artifactVersion
            it.resources[name] = binaryPath
            return it
        }
        def projDir = Paths.get("testprojects", artifactName)
        project.apply(projDir)
        println "-> Successfully generated Maven project ready for upload at: ${projDir.toAbsolutePath()}"\

        println "-> Building generated project JAR file: ${projDir.toAbsolutePath()}"
        def jar = new JDK(projDir).buildJar(artifactName, artifactVersion)
        def pom = projDir.resolve("pom.xml")

        println "-> Publishing ${jar} to MavenLocal (${localRepoOverride ?: '~/.m2'})"
        new Maven(pom, jar, localRepoOverride).publishLocal(artifactGroup, artifactName, artifactVersion)
    }
}


