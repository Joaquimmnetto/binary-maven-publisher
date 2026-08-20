package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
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

    def "publishLocal installs the jar and pom to the local repository"() {
        given:
        def builtJar = fakeBuiltJar("com.example", "mytool", "1.0.0", "linux-x86_64")

        when:
        new PublishArtifact(localRepo).publishLocal(builtJar)

        then:
        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
    }

    def "installing many versions of the same artifactId concurrently does not corrupt the shared local metadata"() {
        // PackagesPipeline shares one PublishArtifact instance across every work item, which now
        // run concurrently. A local Maven repository isn't safe for concurrent installs of the
        // same groupId:artifactId — installing updates a shared, artifact-level
        // maven-metadata-local.xml via read-merge-write with no locking of its own — so this is a
        // direct regression test for PublishArtifact's own localInstallLock, independent of
        // whether PackagesPipeline happens to still be calling it in a way that serializes this.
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
                    publishArtifact.publishLocal(fakeBuiltJar("com.example", "stresstool", version, "linux-x86_64"))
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
