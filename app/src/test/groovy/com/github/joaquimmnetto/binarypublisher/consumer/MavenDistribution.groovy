package com.github.joaquimmnetto.binarypublisher.consumer

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Downloads and caches a real Apache Maven distribution so consumer tests can shell out to a
 * genuine {@code mvn} — including os-maven-plugin's real build-extension lifecycle, which can't
 * be approximated through the Maven Resolver (Aether) libraries alone. Cached under
 * build/test-tools so repeated test runs don't re-download it; wiped by {@code ./gradlew clean}.
 */
class MavenDistribution {

    private static final String VERSION = "3.9.9"
    private static final String ARCHIVE_URL =
            "https://archive.apache.org/dist/maven/maven-3/${VERSION}/binaries/apache-maven-${VERSION}-bin.tar.gz"

    static Path mvnExecutable() {
        Path cacheDir = testToolsDir()
        Path installDir = cacheDir.resolve("apache-maven-${VERSION}")
        Path mvn = installDir.resolve("bin/mvn")
        if (!Files.exists(mvn)) {
            Files.createDirectories(cacheDir)
            Path archive = cacheDir.resolve("apache-maven-${VERSION}-bin.tar.gz")
            if (!Files.exists(archive)) {
                download(URI.create(ARCHIVE_URL), archive)
            }
            extract(archive, cacheDir)
        }
        mvn.toFile().setExecutable(true)
        mvn
    }

    /** A persistent -Dmaven.repo.local cache for consumer-test mvn invocations (plugins/extensions). */
    static Path localRepoCache() {
        Path dir = testToolsDir().resolve("maven-local-repo")
        Files.createDirectories(dir)
        dir
    }

    private static Path testToolsDir() {
        Paths.get("build", "test-tools").toAbsolutePath()
    }

    private static void download(URI uri, Path destination) {
        def request = HttpRequest.newBuilder(uri).GET().build()
        def response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofFile(destination))
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("failed to download Maven distribution: HTTP ${response.statusCode()}")
        }
    }

    private static void extract(Path archive, Path destinationDir) {
        def process = new ProcessBuilder("tar", "-xzf", archive.toString(), "-C", destinationDir.toString())
                .redirectErrorStream(true)
                .start()
        String output = process.inputStream.text
        if (process.waitFor() != 0) {
            throw new IllegalStateException("failed to extract Maven distribution:\n${output}")
        }
    }
}
