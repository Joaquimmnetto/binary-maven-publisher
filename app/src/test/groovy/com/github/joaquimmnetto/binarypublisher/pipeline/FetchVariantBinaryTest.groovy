package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource
import com.github.joaquimmnetto.binarypublisher.domain.WorkItem
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class FetchVariantBinaryTest extends Specification {

    @TempDir
    Path downloadDir

    @TempDir
    Path sourceDir

    def "resolves a local-path variant directly, without downloading, carrying its classifier"() {
        given:
        def binaryFile = Files.write(sourceDir.resolve("mytool"), "fake binary".bytes)
        def explodingDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                throw new AssertionError("should not download a local-path variant")
            }
        }
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, null, binaryFile.toString()))

        when:
        def resolved = fetchResolved(stage(downloadDir, explodingDownloadService), item)

        then:
        resolved.binaryPath == binaryFile
        resolved.group == "com.example"
        resolved.artifactId == "mytool"
        resolved.version == "1.0.0"
        resolved.classifier == "linux-x86_64"
    }

    def "returns empty for a local-path variant whose file does not exist when ignoring missing sources"() {
        given:
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, null, sourceDir.resolve("missing").toString()))

        when:
        def result = stage(downloadDir).fetch(item)

        then:
        result.empty
    }

    def "throws when a local-path variant's file does not exist and missing sources are not ignored"() {
        given:
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, null, sourceDir.resolve("missing").toString()))

        when:
        stage(downloadDir, new BinaryDownloadService(), new GithubReleaseService(), false).fetch(item)

        then:
        def ex = thrown(IllegalArgumentException)
        ex.message.contains("local path")
        ex.message.contains("does not exist")
    }

    def "downloads a url variant to a destination scoped by artifactId/version/classifier"() {
        given:
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "downloaded".bytes)
            }
        }
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, "https://example.org/mytool.bin"))

        when:
        def resolved = fetchResolved(stage(downloadDir, fakeDownloadService), item)

        then:
        resolved.classifier == "linux-x86_64"
        resolved.binaryPath == downloadDir.resolve("mytool").resolve("1.0.0").resolve("linux-x86_64").resolve("mytool.bin")
        Files.exists(resolved.binaryPath)
    }

    def "gives every variant of the same package the same artifactId but a distinct classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("nodejs-linux"), "linux binary".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("nodejs-windows"), "windows binary".bytes)
        def items = [
                new WorkItem("com.example", "nodejs", "1.0.0",
                        new VariantBinary("linux", "x64", null, null, linuxBinary.toString())),
                new WorkItem("com.example", "nodejs", "1.0.0",
                        new VariantBinary("windows", "x64", null, null, windowsBinary.toString())),
        ]
        def fetchStage = stage(downloadDir)

        when:
        def resolved = items.collect { fetchResolved(fetchStage, it) }

        then:
        resolved.every { it.artifactId == "nodejs" }
        resolved.collect { it.classifier } as Set == ["linux-x86_64", "windows-x86_64"] as Set
    }

    def "downloads a github_release variant via GithubReleaseService, resolving its tag and asset name from the version"() {
        given:
        String capturedRepo
        GithubAssetRef capturedAsset
        String capturedToken
        def fakeGithubReleaseService = new GithubReleaseService() {
            @Override
            Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
                capturedRepo = repo
                capturedAsset = asset
                capturedToken = token
                Files.createDirectories(destination.parent)
                Files.write(destination, "examplecli binary".bytes)
            }
        }
        def item = new WorkItem("com.example", "examplecli", "2.0.11",
                new VariantBinary("linux", "x64", "musl", null, null, "v%VERSION%/examplecli-x86_64-unknown-linux-musl"),
                "octo-org/example-cli", "ghp_exampleToken")

        when:
        def resolved = fetchResolved(stage(downloadDir, new BinaryDownloadService(), fakeGithubReleaseService), item)

        then:
        capturedRepo == "octo-org/example-cli"
        capturedAsset.tag == "v2.0.11"
        capturedAsset.assetName == "examplecli-x86_64-unknown-linux-musl"
        capturedToken == "ghp_exampleToken"

        resolved.classifier == "linux-x86_64-musl"
        resolved.binaryPath == downloadDir.resolve("examplecli").resolve("2.0.11").resolve("linux-x86_64-musl")
                .resolve("examplecli-x86_64-unknown-linux-musl")
        Files.exists(resolved.binaryPath)
    }

    def "reuses an already-cached url download instead of downloading it again"() {
        given:
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, "https://example.org/mytool.bin"))
        def cachedFile = downloadDir.resolve("mytool").resolve("1.0.0").resolve("linux-x86_64").resolve("mytool.bin")
        Files.createDirectories(cachedFile.parent)
        Files.write(cachedFile, "already cached".bytes)
        def explodingDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                throw new AssertionError("should not download an already-cached url variant")
            }
        }

        when:
        def resolved = fetchResolved(stage(downloadDir, explodingDownloadService), item)

        then:
        resolved.binaryPath == cachedFile
        resolved.binaryPath.text == "already cached"
    }

    def "reuses an already-cached github_release download instead of downloading it again"() {
        given:
        def item = new WorkItem("com.example", "examplecli", "2.0.11",
                new VariantBinary("linux", "x64", "musl", null, null, "v%VERSION%/examplecli-x86_64-unknown-linux-musl"),
                "octo-org/example-cli", "ghp_exampleToken")
        def cachedFile = downloadDir.resolve("examplecli").resolve("2.0.11").resolve("linux-x86_64-musl")
                .resolve("examplecli-x86_64-unknown-linux-musl")
        Files.createDirectories(cachedFile.parent)
        Files.write(cachedFile, "already cached".bytes)
        def explodingGithubReleaseService = new GithubReleaseService() {
            @Override
            Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
                throw new AssertionError("should not download an already-cached github_release variant")
            }
        }

        when:
        def resolved = fetchResolved(stage(downloadDir, new BinaryDownloadService(), explodingGithubReleaseService), item)

        then:
        resolved.binaryPath == cachedFile
        resolved.binaryPath.text == "already cached"
    }

    def "tries remote sources in order, using the second url when the first download fails"() {
        given:
        def sources = [
                VariantRemoteSource.url("https://example.org/missing.bin"),
                VariantRemoteSource.url("https://example.org/mytool.bin"),
        ]
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, null, sources))
        def attempt = 0
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                attempt++
                if (source.toString().contains("missing")) {
                    throw new IllegalStateException("HTTP 404")
                }
                Files.createDirectories(destination.parent)
                Files.write(destination, "from fallback url".bytes)
            }
        }

        when:
        def resolved = fetchResolved(stage(downloadDir, fakeDownloadService), item)

        then:
        attempt == 2
        resolved.binaryPath.fileName.toString() == "mytool.bin"
        resolved.binaryPath.text == "from fallback url"
    }

    def "tries github_release after a failing url"() {
        given:
        def sources = [
                VariantRemoteSource.url("https://example.org/missing.bin"),
                VariantRemoteSource.githubRelease("v%VERSION%/examplecli-x86_64-unknown-linux-musl"),
        ]
        def item = new WorkItem("com.example", "examplecli", "2.0.11",
                new VariantBinary("linux", "x64", "musl", null, sources),
                "octo-org/example-cli", "ghp_exampleToken")
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                throw new IllegalStateException("HTTP 404")
            }
        }
        def fakeGithubReleaseService = new GithubReleaseService() {
            @Override
            Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "from github".bytes)
            }
        }

        when:
        def resolved = fetchResolved(stage(downloadDir, fakeDownloadService, fakeGithubReleaseService), item)

        then:
        resolved.binaryPath.fileName.toString() == "examplecli-x86_64-unknown-linux-musl"
        resolved.binaryPath.text == "from github"
    }

    def "returns empty when every remote source fails and missing sources are ignored"() {
        given:
        def sources = [
                VariantRemoteSource.url("https://example.org/a.bin"),
                VariantRemoteSource.url("https://example.org/b.bin"),
        ]
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, null, sources))
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                throw new IllegalStateException("HTTP 404")
            }
        }

        when:
        def result = stage(downloadDir, fakeDownloadService).fetch(item)

        then:
        result.empty
    }

    def "throws when every remote source fails and missing sources are not ignored"() {
        given:
        def sources = [
                VariantRemoteSource.url("https://example.org/a.bin"),
                VariantRemoteSource.url("https://example.org/b.bin"),
        ]
        def item = new WorkItem("com.example", "mytool", "1.0.0",
                new VariantBinary("linux", "x64", null, null, sources))
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                throw new IllegalStateException("HTTP 404")
            }
        }

        when:
        stage(downloadDir, fakeDownloadService, new GithubReleaseService(), false).fetch(item)

        then:
        def ex = thrown(IllegalArgumentException)
        ex.message.startsWith("All 2 remote source(s) failed:")
    }

    private static FetchVariantBinary stage(Path downloadDir,
                                            BinaryDownloadService downloadService = new BinaryDownloadService(),
                                            GithubReleaseService githubReleaseService = new GithubReleaseService(),
                                            boolean ignoreMissingSources = true) {
        new FetchVariantBinary(downloadDir, ignoreMissingSources, downloadService, githubReleaseService)
    }

    private static def fetchResolved(FetchVariantBinary stage, WorkItem item) {
        stage.fetch(item).get()
    }
}
