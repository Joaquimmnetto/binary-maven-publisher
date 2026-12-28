package com.github.joaquimmnetto.binarypublisher.gradle

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.gradle.tasks.BuildManifest
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.sun.net.httpserver.HttpServer
import spock.lang.Specification
import spock.lang.TempDir

import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

class MavenArtifactPublisherSpec extends Specification {

    @TempDir
    Path tempDir

    private final MavenArtifactPublisher publisher = new MavenArtifactPublisher()
    private final Logger silentLogger = Logger.console(true, false, false)

    def "publishes classified jars plus POM and Gradle module metadata to local repository"() {
        given:
        def localRepo = tempDir.resolve("local-repo")
        def version = createBuiltVersion("com.example", "mytool", "1.0.0", ["linux-x86_64"], true)

        when:
        def result = publisher.publishToMavenLocal([version], Optional.of(localRepo), Optional.empty(), silentLogger)

        then:
        result.isSuccess()
        result.value() == [version]
        def dir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(dir.resolve("mytool-1.0.0-linux-x86_64.jar"))
        Files.exists(dir.resolve("mytool-1.0.0.pom"))
        Files.exists(dir.resolve("mytool-1.0.0.module"))
    }

    def "deploys to remote file:// repository using isolated session dir without touching ~/.m2"() {
        given:
        def remoteRepo = tempDir.resolve("remote-repo")
        def sessionDir = tempDir.resolve("aether-session")
        def version = createBuiltVersion("com.example", "filetool", "1.0.0", ["linux-x86_64"], true)

        when:
        def result = publisher.publishToRemote(
                [version], remoteRepo.toUri(), "fileRepo",
                Optional.empty(), Optional.empty(), sessionDir, silentLogger)

        then:
        result.isSuccess()
        result.value() == [version]
        def dir = remoteRepo.resolve("com/example/filetool/1.0.0")
        Files.exists(dir.resolve("filetool-1.0.0-linux-x86_64.jar"))
        Files.exists(dir.resolve("filetool-1.0.0.pom"))
        Files.exists(dir.resolve("filetool-1.0.0.module"))
        Files.isDirectory(sessionDir)
    }

    def "deploys over authenticated HTTP to a loopback server with safe constant repositoryId"() {
        given:
        Map<String, byte[]> uploads = new ConcurrentHashMap<>()
        List<String> authHeaders = Collections.synchronizedList([])
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                authHeaders.add(exchange.requestHeaders.getFirst("Authorization"))
                if (exchange.requestMethod == "PUT") {
                    uploads[exchange.requestURI.path] = exchange.requestBody.readAllBytes()
                    exchange.sendResponseHeaders(201, -1)
                } else {
                    exchange.sendResponseHeaders(404, -1)
                }
            } finally {
                exchange.close()
            }
        }
        server.start()
        def repoUrl = URI.create("http://127.0.0.1:${server.address.port}/maven")
        def sessionDir = tempDir.resolve("http-session")
        def version = createBuiltVersion("com.example", "httptool", "2.0.0", ["linux-x86_64"], true)
        def expectedAuth = "Basic " + Base64.encoder.encodeToString("alice:secret".getBytes(StandardCharsets.UTF_8))

        when:
        def result = publisher.publishToRemote(
                [version], repoUrl, "Internal / Staging > Repo",
                Optional.of("alice"), Optional.of("secret"), sessionDir, silentLogger)

        then:
        result.isSuccess()
        result.value() == [version]
        authHeaders.every { it == expectedAuth }
        uploads.keySet().contains("/maven/com/example/httptool/2.0.0/httptool-2.0.0-linux-x86_64.jar")
        uploads.keySet().contains("/maven/com/example/httptool/2.0.0/httptool-2.0.0.pom")
        uploads.keySet().contains("/maven/com/example/httptool/2.0.0/httptool-2.0.0.module")
        !Files.exists(sessionDir.resolve("com/example/httptool/2.0.0/httptool-2.0.0-linux-x86_64.jar"))

        cleanup:
        server?.stop(0)
    }

    def "throws IllegalArgumentException upfront when password is supplied without username even with empty versions"() {
        when:
        publisher.publishToRemote(
                [], URI.create("https://example.invalid/repo"), "example",
                username, password, tempDir.resolve("session"), silentLogger)

        then:
        thrown(IllegalArgumentException)

        where:
        username            | password
        Optional.empty()    | Optional.of("secret")
        Optional.of("   ")  | Optional.of("secret")
    }

    def "treats blank username and password as unauthenticated"() {
        given:
        def remoteRepo = tempDir.resolve("blank-auth-repo")
        def version = createBuiltVersion("com.example", "anon", "1.0.0", ["linux-x86_64"], false)

        when:
        def result = publisher.publishToRemote(
                [version], remoteRepo.toUri(), "anonRepo",
                Optional.of("   "), Optional.of("   "), tempDir.resolve("blank-session"), silentLogger)

        then:
        result.isSuccess()
        result.value() == [version]
    }

    def "preserves leading and trailing whitespace in username and password"() {
        given:
        List<String> authHeaders = Collections.synchronizedList([])
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                authHeaders.add(exchange.requestHeaders.getFirst("Authorization"))
                if (exchange.requestMethod == "PUT") {
                    exchange.requestBody.readAllBytes()
                    exchange.sendResponseHeaders(201, -1)
                } else {
                    exchange.sendResponseHeaders(404, -1)
                }
            } finally {
                exchange.close()
            }
        }
        server.start()
        def repoUrl = URI.create("http://127.0.0.1:${server.address.port}/maven")
        def version = createBuiltVersion("com.example", "wscreds", "1.0.0", ["linux-x86_64"], false)
        def expectedAuth = "Basic " + Base64.encoder.encodeToString(" alice : s3cr3t ".getBytes(StandardCharsets.UTF_8))

        when:
        def result = publisher.publishToRemote(
                [version], repoUrl, "wsRepo",
                Optional.of(" alice "), Optional.of(" s3cr3t "), tempDir.resolve("ws-session"), silentLogger)

        then:
        result.isSuccess()
        !authHeaders.isEmpty()
        authHeaders.every { it == expectedAuth }

        cleanup:
        server?.stop(0)
    }

    def "rejects directory paths in requireFile and skips version metadata"() {
        given:
        def localRepo = tempDir.resolve("dir-reject-local")
        def dirAsJar = Files.createDirectories(tempDir.resolve("a-dir"))
        def pomFile = Files.writeString(tempDir.resolve("dir-reject.pom"), "<project/>")
        def metadata = new VersionMetadata("com.example", "dirtool", "1.0.0", pomFile, Optional.empty())
        def version = new BuiltPackageVersion("com.example", "dirtool", "1.0.0", [
                new BuiltJar(dirAsJar, pomFile, "com.example", "dirtool", "1.0.0", "linux-x86_64"),
        ], Optional.of(metadata))

        when:
        def result = publisher.publishToMavenLocal([version], Optional.of(localRepo), Optional.empty(), silentLogger)

        then:
        result.hasErrors()
        result.value().isEmpty()
        result.errors().size() == 1
        result.errors()[0].message.contains("regular file")
        result.errors()[0].message.contains(dirAsJar.fileName.toString())
        !Files.exists(localRepo.resolve("com/example/dirtool/1.0.0/dirtool-1.0.0.pom"))
    }

    def "records metadata publish failure after variant jars succeed on both local and remote"() {
        given:
        def localRepo = tempDir.resolve("badmeta-local")
        def remoteRepo = tempDir.resolve("badmeta-remote")
        def goodJar = Files.write(tempDir.resolve("badmeta.jar"), "jar".bytes)
        def missingPom = tempDir.resolve("missing.pom")
        def metadata = new VersionMetadata("com.example", "badmeta", "1.0.0", missingPom, Optional.empty())
        def version = new BuiltPackageVersion("com.example", "badmeta", "1.0.0", [
                new BuiltJar(goodJar, missingPom, "com.example", "badmeta", "1.0.0", "linux-x86_64"),
        ], Optional.of(metadata))

        when:
        def localResult = publisher.publishToMavenLocal([version], Optional.of(localRepo), Optional.empty(), silentLogger)
        def remoteResult = publisher.publishToRemote(
                [version], remoteRepo.toUri(), "badMetaRepo",
                Optional.empty(), Optional.empty(), tempDir.resolve("badmeta-session"), silentLogger)

        then:
        localResult.hasErrors()
        localResult.value().isEmpty()
        localResult.errors().size() == 1
        localResult.errors()[0].packageName == "com.example:badmeta:1.0.0"
        Files.exists(localRepo.resolve("com/example/badmeta/1.0.0/badmeta-1.0.0-linux-x86_64.jar"))
        !Files.exists(localRepo.resolve("com/example/badmeta/1.0.0/badmeta-1.0.0.pom"))

        remoteResult.hasErrors()
        remoteResult.value().isEmpty()
        remoteResult.errors().size() == 1
        remoteResult.errors()[0].packageName == "com.example:badmeta:1.0.0"
        Files.exists(remoteRepo.resolve("com/example/badmeta/1.0.0/badmeta-1.0.0-linux-x86_64.jar"))
        !Files.exists(remoteRepo.resolve("com/example/badmeta/1.0.0/badmeta-1.0.0.pom"))
    }

    def "skips version metadata on both local and remote publish when any variant jar fails"() {
        given:
        def localRepo = tempDir.resolve("partial-local")
        def remoteRepo = tempDir.resolve("partial-remote")
        def goodJar = Files.write(tempDir.resolve("good.jar"), "jar".bytes)
        def missingJar = tempDir.resolve("does-not-exist.jar")
        def pomFile = Files.writeString(tempDir.resolve("partial.pom"), "<project/>")
        def metadata = new VersionMetadata("com.example", "partial", "1.0.0", pomFile, Optional.empty())
        def version = new BuiltPackageVersion("com.example", "partial", "1.0.0", [
                new BuiltJar(goodJar, pomFile, "com.example", "partial", "1.0.0", "linux-x86_64"),
                new BuiltJar(missingJar, pomFile, "com.example", "partial", "1.0.0", "windows-x86_64"),
        ], Optional.of(metadata))

        when:
        def localResult = publisher.publishToMavenLocal([version], Optional.of(localRepo), Optional.empty(), silentLogger)
        def remoteResult = publisher.publishToRemote(
                [version], remoteRepo.toUri(), "partialRepo",
                Optional.empty(), Optional.empty(), tempDir.resolve("partial-session"), silentLogger)

        then:
        localResult.hasErrors()
        localResult.value().isEmpty()
        localResult.errors().size() == 1
        localResult.errors()[0].packageName == "com.example:partial:1.0.0:windows-x86_64"
        Files.exists(localRepo.resolve("com/example/partial/1.0.0/partial-1.0.0-linux-x86_64.jar"))
        !Files.exists(localRepo.resolve("com/example/partial/1.0.0/partial-1.0.0.pom"))

        remoteResult.hasErrors()
        remoteResult.value().isEmpty()
        remoteResult.errors().size() == 1
        remoteResult.errors()[0].packageName == "com.example:partial:1.0.0:windows-x86_64"
        Files.exists(remoteRepo.resolve("com/example/partial/1.0.0/partial-1.0.0-linux-x86_64.jar"))
        !Files.exists(remoteRepo.resolve("com/example/partial/1.0.0/partial-1.0.0.pom"))
    }

    def "round-trips POM-only VersionMetadata (empty gradleModulePath) through BuildManifest and publishes it"() {
        given:
        def manifestFile = tempDir.resolve("manifest.json")
        def localRepo = tempDir.resolve("pom-only-repo")
        def original = createBuiltVersion("com.example", "muslonly", "1.0.0", ["linux-x86_64-musl"], false)

        when:
        BuildManifest.write(manifestFile, [original])
        def reloaded = BuildManifest.read(manifestFile)
        def result = publisher.publishToMavenLocal(reloaded, Optional.of(localRepo), Optional.empty(), silentLogger)

        then:
        reloaded.size() == 1
        reloaded[0].metadata().present
        reloaded[0].metadata().get().gradleModulePath().empty
        reloaded[0].jars()[0].jarPath().absolute
        result.isSuccess()
        def dir = localRepo.resolve("com/example/muslonly/1.0.0")
        Files.exists(dir.resolve("muslonly-1.0.0-linux-x86_64-musl.jar"))
        Files.exists(dir.resolve("muslonly-1.0.0.pom"))
        !Files.exists(dir.resolve("muslonly-1.0.0.module"))
    }

    def "resolveLocalRepository respects override, maven.repo.local, settings.xml with user.home expansion, and default"() {
        given:
        def fakeHome = tempDir.resolve("fake-home")
        def m2Dir = Files.createDirectories(fakeHome.resolve(".m2"))
        Files.writeString(m2Dir.resolve("settings.xml"), """
            <settings>
                <localRepository>\${user.home}/custom-repo/../final-repo</localRepository>
            </settings>
        """)
        def overrideDir = tempDir.resolve("override")
        def propDir = tempDir.resolve("prop-repo")

        expect:
        MavenArtifactPublisher.resolveLocalRepository(Optional.of(overrideDir), Optional.of(propDir.toString()), fakeHome) ==
                overrideDir.toAbsolutePath().normalize()
        MavenArtifactPublisher.resolveLocalRepository(Optional.empty(), Optional.of(propDir.toString()), fakeHome) ==
                propDir.toAbsolutePath().normalize()
        MavenArtifactPublisher.resolveLocalRepository(Optional.empty(), Optional.of("   "), fakeHome) ==
                fakeHome.resolve("final-repo").toAbsolutePath().normalize()

        when:
        Files.delete(m2Dir.resolve("settings.xml"))

        then:
        MavenArtifactPublisher.resolveLocalRepository(Optional.empty(), Optional.empty(), fakeHome) ==
                fakeHome.resolve(".m2/repository").toAbsolutePath().normalize()
    }

    private BuiltPackageVersion createBuiltVersion(String group, String artifactId, String version,
                                                   List<String> classifiers, boolean includeModule) {
        def workDir = Files.createDirectories(tempDir.resolve("${artifactId}-${version}"))
        def pom = Files.writeString(workDir.resolve("${artifactId}-${version}.pom"),
                "<project><modelVersion>4.0.0</modelVersion><groupId>${group}</groupId>" +
                        "<artifactId>${artifactId}</artifactId><version>${version}</version>" +
                        "<packaging>pom</packaging></project>")
        def modulePath = includeModule
                ? Optional.of(Files.writeString(workDir.resolve("${artifactId}-${version}.module"), '{"formatVersion":"1.1"}'))
                : Optional.<Path>empty()
        def jars = classifiers.collect { classifier ->
            def jarFile = Files.write(workDir.resolve("${artifactId}-${version}-${classifier}.jar"), "fake jar".bytes)
            new BuiltJar(jarFile, pom, group, artifactId, version, classifier)
        }
        new BuiltPackageVersion(group, artifactId, version, jars,
                Optional.of(new VersionMetadata(group, artifactId, version, pom, modulePath)))
    }
}
