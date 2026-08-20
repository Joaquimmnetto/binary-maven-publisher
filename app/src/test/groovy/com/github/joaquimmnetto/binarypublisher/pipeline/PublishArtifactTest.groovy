package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PublishArtifactTest extends Specification {

    @TempDir
    Path localRepo

    @TempDir
    Path workDir

    @TempDir
    Path metadataStaging

    def "publishClassifierJarLocal installs only the classified jar"() {
        given:
        def builtJar = fakeBuiltJar("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        new PublishArtifact(localRepo).publishClassifierJarLocal(builtJar)

        then:
        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0-linux-x86_64.jar"))
        !Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
    }

    def "publishVersionMetadataLocal installs aggregator pom and gradle module"() {
        given:
        def builtJar = fakeBuiltJar("com.example", "mytool", "1.0.0", "linux-x86_64")
        def publish = new PublishArtifact(localRepo)
        publish.publishClassifierJarLocal(builtJar)
        def published = [new PublishedClassifierJar("com.example", "mytool", "1.0.0", "linux-x86_64", builtJar.jarPath)]
        new FinalizeVersionPublication(metadataStaging, publish)
                .finalizeVersion("com.example", "mytool", "1.0.0", published, ["linux-x86_64"] as Set)

        expect:
        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
        Files.exists(installedDir.resolve("mytool-1.0.0.module"))
        installedDir.resolve("mytool-1.0.0.pom").text.contains("<packaging>pom</packaging>")
    }

    def "installing many versions of the same artifactId concurrently does not corrupt the shared local metadata"() {
        given:
        def versionCount = 30
        def versions = (1..versionCount).collect { "1.0.${it}" }
        def publishArtifact = new PublishArtifact(localRepo)
        def pool = Executors.newFixedThreadPool(8)
        def latch = new CountDownLatch(versions.size())
        def failures = Collections.synchronizedList([])

        when:
        versions.each { version ->
            pool.submit {
                try {
                    publishArtifact.publishClassifierJarLocal(
                            fakeBuiltJar("com.example", "stresstool", version, "linux-x86_64"))
                } catch (Throwable t) {
                    failures << t
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await(60, TimeUnit.SECONDS)
        pool.shutdown()

        then:
        failures.isEmpty()
        versions.every { version ->
            Files.exists(localRepo.resolve("com/example/stresstool/${version}/stresstool-${version}-linux-x86_64.jar"))
        }

        def metadataFile = localRepo.resolve("com/example/stresstool/maven-metadata-local.xml")
        Files.exists(metadataFile)
        def listedVersions = (metadataFile.text =~ /<version>([^<]+)<\/version>/).collect { it[1] }
        listedVersions.sort() == versions.sort()
    }

    private BuiltJar fakeBuiltJar(String group, String artifactId, String version, String classifier) {
        def dir = Files.createDirectories(workDir.resolve("${artifactId}-${version}-${classifier}"))
        def jar = Files.write(dir.resolve("${artifactId}.jar"), "fake jar".bytes)
        def pom = Files.write(dir.resolve("${artifactId}.pom"), "<project/>".bytes)
        new BuiltJar(jar, pom, group, artifactId, version, classifier)
    }
}
