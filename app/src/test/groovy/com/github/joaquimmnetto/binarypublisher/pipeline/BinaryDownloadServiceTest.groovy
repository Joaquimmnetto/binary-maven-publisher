package com.github.joaquimmnetto.binarypublisher.pipeline

import com.sun.net.httpserver.HttpServer
import spock.lang.Specification
import spock.lang.TempDir

import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path

class BinaryDownloadServiceTest extends Specification {

    @TempDir
    Path downloadDir

    def "downloads a direct 200 response to the destination file"() {
        given:
        def server = fakeHttpServer { exchange ->
            byte[] body = "direct binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        def destination = downloadDir.resolve("tool.bin")

        when:
        def result = new BinaryDownloadService().download(URI.create(baseUrl(server)), destination)

        then:
        result == destination
        destination.text == "direct binary"

        cleanup:
        server?.stop(0)
    }

    def "follows a redirect to fetch the real content, rather than writing the redirect response"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/redirecting-asset") { exchange ->
            exchange.responseHeaders.add("Location", "${baseUrl(server)}/real-asset")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.createContext("/real-asset") { exchange ->
            byte[] body = "the real binary content".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
            exchange.close()
        }
        server.start()
        def destination = downloadDir.resolve("tool.bin")

        when:
        new BinaryDownloadService().download(URI.create("${baseUrl(server)}/redirecting-asset"), destination)

        then:
        destination.text == "the real binary content"

        cleanup:
        server?.stop(0)
    }

    def "throws when the response is an error status, leaving no destination or temp file behind"() {
        given:
        def server = fakeHttpServer { exchange -> exchange.sendResponseHeaders(404, -1) }
        def destination = downloadDir.resolve("tool.bin")

        when:
        new BinaryDownloadService().download(URI.create(baseUrl(server)), destination)

        then:
        thrown(IllegalStateException)
        !Files.exists(destination)
        !Files.exists(downloadDir.resolve("tool.bin.part"))

        cleanup:
        server?.stop(0)
    }

    def "leaves no destination or temp file behind when the connection drops mid-transfer"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            // Promises far more bytes than are actually written, then closes early — simulates a
            // dropped connection so the client sees a transfer failure partway through the body.
            exchange.sendResponseHeaders(200, 10_000)
            exchange.responseBody.withCloseable { it.write("too short".bytes) }
        }
        server.start()
        def destination = downloadDir.resolve("tool.bin")

        when:
        new BinaryDownloadService().download(URI.create(baseUrl(server)), destination)

        then:
        thrown(IOException)
        !Files.exists(destination)
        !Files.exists(downloadDir.resolve("tool.bin.part"))

        cleanup:
        server?.stop(0)
    }

    private static HttpServer fakeHttpServer(Closure<Void> handler) {
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                handler(exchange)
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
}
