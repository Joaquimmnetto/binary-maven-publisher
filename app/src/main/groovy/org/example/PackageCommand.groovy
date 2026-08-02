package org.example

import java.nio.file.Path

/**
 * Wraps a single binary into a synthetic Maven artifact and publishes it, running the
 * BinaryWrapperProject -> JDK -> Maven pipeline end to end.
 */
class PackageCommand {

    final Path stagingDir
    final Path localRepoOverride

    PackageCommand(Path stagingDir, Path localRepoOverride = null) {
        this.stagingDir = stagingDir
        this.localRepoOverride = localRepoOverride
    }

    void execute(Path binaryPath, String artifactGroup, String artifactName, String artifactVersion) {
        def project = new BinaryWrapperProject().with {
            it.name = artifactName
            it.group = artifactGroup
            it.version = artifactVersion
            it.resources[name] = binaryPath
            return it
        }
        def projDir = stagingDir.resolve(artifactName)
        project.apply(projDir)
        println "-> Successfully generated Maven project ready for upload at: ${projDir.toAbsolutePath()}"

        println "-> Building generated project JAR file: ${projDir.toAbsolutePath()}"
        def jar = new JDK(projDir).buildJar(artifactName, artifactVersion)
        def pom = projDir.resolve("pom.xml")

        println "-> Publishing ${jar} to MavenLocal (${localRepoOverride ?: '~/.m2'})"
        new Maven(pom, jar, localRepoOverride).publishLocal(artifactGroup, artifactName, artifactVersion)
    }
}
