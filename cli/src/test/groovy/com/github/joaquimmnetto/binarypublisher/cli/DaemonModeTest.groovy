package com.github.joaquimmnetto.binarypublisher.cli

import com.sun.net.httpserver.HttpServer
import spock.lang.Specification
import spock.lang.TempDir

import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path

class DaemonModeTest extends Specification {

    @TempDir
    Path localRepo

    @TempDir
    Path configDir

    @TempDir
    Path cacheDir

    private static void waitUntil(long timeoutMs = 20000, Closure<Boolean> condition) {
        long deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met within ${timeoutMs}ms")
            }
            Thread.sleep(100)
        }
    }

    def "daemon mode never re-processes a package that was untouched by a later, unrelated edit"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            byte[] body = "fake binary for ${exchange.requestURI.path}".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()
        def port = server.address.port

        def yamlFile = configDir.resolve("packages.yaml")
        Files.writeString(yamlFile, packagesYaml(port, ["toola"]))

        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.setOut(new PrintStream(captured))

        def daemonThread = new Thread({
            Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                      "--cache-dir", cacheDir.toString(), "--daemon-mode", "--verbose"] as String[])
        })
        daemonThread.daemon = true
        daemonThread.uncaughtExceptionHandler = { Thread t, Throwable e -> } as Thread.UncaughtExceptionHandler

        when: "the daemon starts and publishes the initial config (toola only)"
        daemonThread.start()
        waitUntil { Files.exists(jarPath("toola")) }
        Thread.sleep(500)

        and: "toolb is added; toola is untouched"
        Files.writeString(yamlFile, packagesYaml(port, ["toola", "toolb"]))
        waitUntil { Files.exists(jarPath("toolb")) }
        Thread.sleep(500)

        and: "toolc is added; toola and toolb are untouched"
        Files.writeString(yamlFile, packagesYaml(port, ["toola", "toolb", "toolc"]))
        waitUntil { Files.exists(jarPath("toolc")) }
        Thread.sleep(500)

        then: "every package's fetch stage ran exactly once, the tick it was actually added"
        def output = captured.toString()
        fetchCount(output, "toola") == 1
        fetchCount(output, "toolb") == 1
        fetchCount(output, "toolc") == 1

        cleanup:
        System.setOut(originalOut)
        daemonThread?.interrupt()
        server?.stop(0)
    }

    private Path jarPath(String artifactId) {
        localRepo.resolve("com/joaquimmnetto/test/yaml/${artifactId}/1.0.0/${artifactId}-1.0.0-linux-x86_64.jar")
    }

    private static int fetchCount(String output, String artifactId) {
        output.count("[com.joaquimmnetto.test.yaml:${artifactId}:1.0.0:linux-x86_64] Starting fetch")
    }

    private static String packagesYaml(int port, List<String> artifactIds) {
        def entries = artifactIds.collect { artifactId ->
            """  com.joaquimmnetto.test.yaml:${artifactId}:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${port}/${artifactId}-%VERSION%-%OS%-%ARCH%.bin
"""
        }.join()
        "packages:\n${entries}"
    }
}
