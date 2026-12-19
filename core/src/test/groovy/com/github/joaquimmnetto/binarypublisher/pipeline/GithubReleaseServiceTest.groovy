package com.github.joaquimmnetto.binarypublisher.pipeline

import com.sun.net.httpserver.HttpServer
import groovy.json.JsonOutput
import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef
import spock.lang.Specification
import spock.lang.TempDir

import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path

/**
 * Exercises GithubReleaseService against a loopback HttpServer fixture that plays the GitHub API,
 * rather than the real network — same technique AppTest uses for BinaryDownloadService.
 */
class GithubReleaseServiceTest extends Specification {

    @TempDir
    Path downloadDir

    def "lists release versions, excluding drafts and pre-releases, stripping a leading v from the tag"() {
        given:
        def releases = [
                [tag_name: "v2.0.11", draft: false, prerelease: false],
                [tag_name: "v2.0.10", draft: false, prerelease: false],
                [tag_name: "v2.0.9-rc1", draft: false, prerelease: true],
                [tag_name: "v2.0.8", draft: true, prerelease: false],
        ]
        def server = fakeGithubApi { exchange, path ->
            assert path == "/repos/octo-org/example-cli/releases"
            respondJson(exchange, 200, releases)
        }

        when:
        def versions = new GithubReleaseService(baseUrl(server))
                .listReleaseVersions("octo-org/example-cli", null)

        then:
        versions == ["2.0.11", "2.0.10"]

        cleanup:
        server?.stop(0)
    }

    def "downloads a release asset by tag and name, sending the bearer token on both API requests"() {
        given:
        List<String> authHeadersSeen = []
        def server = fakeGithubApi { exchange, path ->
            authHeadersSeen << exchange.requestHeaders.getFirst("Authorization")
            if (path == "/repos/octo-org/example-cli/releases/tags/v2.0.11") {
                respondJson(exchange, 200, [assets: [[id: 42, name: "examplecli-x86_64-unknown-linux-musl"]]])
            } else if (path == "/repos/octo-org/example-cli/releases/assets/42") {
                respondBytes(exchange, 200, "examplecli binary content".bytes)
            } else {
                respondBytes(exchange, 404, [] as byte[])
            }
        }
        def destination = downloadDir.resolve("examplecli-x86_64-unknown-linux-musl")

        when:
        def result = new GithubReleaseService(baseUrl(server)).downloadAsset(
                "octo-org/example-cli", new GithubAssetRef("v2.0.11", "examplecli-x86_64-unknown-linux-musl"),
                destination, "ghp_exampleToken")

        then:
        result == destination
        destination.text == "examplecli binary content"
        authHeadersSeen == ["Bearer ghp_exampleToken", "Bearer ghp_exampleToken"]

        cleanup:
        server?.stop(0)
    }

    def "sends no Authorization header when no token is supplied"() {
        given:
        String authHeaderSeen = "unset"
        def server = fakeGithubApi { exchange, path ->
            authHeaderSeen = exchange.requestHeaders.getFirst("Authorization")
            respondJson(exchange, 200, [])
        }

        when:
        new GithubReleaseService(baseUrl(server)).listReleaseVersions("com.example/tool", token)

        then:
        authHeaderSeen == null

        cleanup:
        server?.stop(0)

        where:
        token << [null, ""]
    }

    def "ignores null fields and non-object entries when listing release versions"() {
        given:
        def rawBody = '[{"tag_name":"v1.2.3","draft":null,"prerelease":null},' +
                '{"tag_name":null,"draft":false,"prerelease":false},"not-an-object"]'
        def server = fakeGithubApi { exchange, path ->
            respondBytes(exchange, 200, rawBody.getBytes("UTF-8"))
        }

        when:
        def versions = new GithubReleaseService(baseUrl(server))
                .listReleaseVersions("octo-org/example-cli", null)

        then:
        versions == ["1.2.3"]

        cleanup:
        server?.stop(0)
    }

    def "fails fast when listReleaseVersions receives a JSON object instead of an array"() {
        given:
        def server = fakeGithubApi { exchange, path ->
            respondBytes(exchange, 200, "{}".getBytes("UTF-8"))
        }

        when:
        new GithubReleaseService(baseUrl(server)).listReleaseVersions("com.example/tool", null)

        then:
        thrown(IllegalStateException)

        cleanup:
        server?.stop(0)
    }

    def "fails fast on malformed or null-valued release payloads during asset lookup (#label)"() {
        given:
        def server = fakeGithubApi { exchange, path ->
            respondBytes(exchange, 200, body.getBytes("UTF-8"))
        }
        def destination = downloadDir.resolve("tool")

        when:
        new GithubReleaseService(baseUrl(server)).downloadAsset(
                "com.example/tool", new GithubAssetRef("v1.0.0", "tool-linux"), destination, null)

        then:
        thrown(IllegalStateException)
        !Files.exists(destination)
        !Files.exists(downloadDir.resolve("tool.part"))

        cleanup:
        server?.stop(0)

        where:
        label          | body
        "non-object"   | '[]'
        "null assets"  | '{"assets":null}'
        "null name"    | '{"assets":[{"id":42,"name":null}]}'
        "null id"      | '{"assets":[{"id":null,"name":"tool-linux"}]}'
    }

    def "fails fast when the release lookup for a tag returns a non-2xx/3xx status"() {
        given:
        def server = fakeGithubApi { exchange, path -> respondBytes(exchange, 404, [] as byte[]) }
        def destination = downloadDir.resolve("tool")

        when:
        new GithubReleaseService(baseUrl(server)).downloadAsset(
                "com.example/tool", new GithubAssetRef("v1.0.0", "tool-linux"), destination, null)

        then:
        thrown(IllegalStateException)
        !Files.exists(destination)
        !Files.exists(downloadDir.resolve("tool.part"))

        cleanup:
        server?.stop(0)
    }

    def "fails fast when a release has no asset matching the requested name"() {
        given:
        def server = fakeGithubApi { exchange, path -> respondJson(exchange, 200, [assets: [[id: 1, name: "other-asset"]]]) }
        def destination = downloadDir.resolve("tool")

        when:
        new GithubReleaseService(baseUrl(server)).downloadAsset(
                "com.example/tool", new GithubAssetRef("v1.0.0", "tool-linux"), destination, null)

        then:
        thrown(IllegalStateException)
        !Files.exists(destination)
        !Files.exists(downloadDir.resolve("tool.part"))

        cleanup:
        server?.stop(0)
    }

    def "leaves no destination or temp file behind when the asset download fails after the asset id is resolved"() {
        given:
        def server = fakeGithubApi { exchange, path ->
            if (path == "/repos/com.example/tool/releases/tags/v1.0.0") {
                respondJson(exchange, 200, [assets: [[id: 42, name: "tool-linux"]]])
            } else {
                respondBytes(exchange, 500, [] as byte[])
            }
        }
        def destination = downloadDir.resolve("tool")

        when:
        new GithubReleaseService(baseUrl(server)).downloadAsset(
                "com.example/tool", new GithubAssetRef("v1.0.0", "tool-linux"), destination, null)

        then:
        thrown(IllegalStateException)
        !Files.exists(destination)
        !Files.exists(downloadDir.resolve("tool.part"))

        cleanup:
        server?.stop(0)
    }

    private static HttpServer fakeGithubApi(Closure<Void> handler) {
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                handler(exchange, exchange.requestURI.path)
            } finally {
                exchange.close()
            }
        }
        server.start()
        server
    }

    private static String baseUrl(HttpServer server) {
        "http://127.0.0.1:${server.address.port}"
    }

    private static void respondJson(exchange, int status, Object body) {
        respondBytes(exchange, status, JsonOutput.toJson(body).bytes)
    }

    private static void respondBytes(exchange, int status, byte[] body) {
        exchange.sendResponseHeaders(status, body.length)
        exchange.responseBody.withCloseable { it.write(body) }
    }
}
