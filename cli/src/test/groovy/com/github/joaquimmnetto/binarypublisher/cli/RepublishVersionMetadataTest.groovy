package com.github.joaquimmnetto.binarypublisher.cli

import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class RepublishVersionMetadataTest extends Specification {

    @TempDir
    Path localRepo

    def "rebuilds aggregator pom and gradle module metadata for existing jars"() {
        given:
        Path versionDir = Files.createDirectories(localRepo.resolve("com/example/mytool/1.0.0"))
        Files.write(versionDir.resolve("mytool-1.0.0-linux-x86_64.jar"), "fake jar".bytes)

        when:
        def exitCode = RepublishVersionMetadata.run([
                localRepo.toString(), "com.example", "mytool", "1.0.0", "linux-x86_64"
        ] as String[])

        then:
        exitCode == 0
        Files.exists(versionDir.resolve("mytool-1.0.0.pom"))
        Files.exists(versionDir.resolve("mytool-1.0.0.module"))
    }

    def "rebuilds pom-only metadata for musl-only classifiers"() {
        given:
        Path versionDir = Files.createDirectories(localRepo.resolve("com/example/musltool/1.0.0"))
        Files.write(versionDir.resolve("musltool-1.0.0-linux-x86_64-musl.jar"), "fake jar".bytes)

        when:
        def exitCode = RepublishVersionMetadata.run([
                localRepo.toString(), "com.example", "musltool", "1.0.0", "linux-x86_64-musl"
        ] as String[])

        then:
        exitCode == 0
        Files.exists(versionDir.resolve("musltool-1.0.0.pom"))
        !Files.exists(versionDir.resolve("musltool-1.0.0.module"))
    }

    def "returns 1 when jar is missing or insufficient args are passed"() {
        given:
        Path versionDir = Files.createDirectories(localRepo.resolve("com/example/missing/1.0.0"))
        assert Files.isDirectory(versionDir)

        expect:
        RepublishVersionMetadata.run([] as String[]) == 1
        RepublishVersionMetadata.run([
                localRepo.toString(), "com.example", "missing", "1.0.0", "linux-x86_64"
        ] as String[]) == 1
    }
}
