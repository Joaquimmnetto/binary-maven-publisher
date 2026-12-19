package com.github.joaquimmnetto.binarypublisher.cli

import com.sun.net.httpserver.HttpServer
import spock.lang.Specification
import spock.lang.TempDir

import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger

class AppTest extends Specification {
    @TempDir
    Path localRepo

    @TempDir
    Path configDir

    @TempDir
    Path cacheDir

    def "publishes every package declared in a --yaml config end-to-end"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:webtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/webtool-%VERSION%-%OS%-%ARCH%.bin
""")

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString()] as String[])

        then:
        exitCode == 0
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/webtool/1.0.0")
        Files.exists(installedDir.resolve("webtool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("webtool-1.0.0.pom"))

        cleanup:
        server?.stop(0)
    }

    def "accepts --local-maven and --yaml in either order"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:precedencetool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/precedencetool-%VERSION%-%OS%-%ARCH%.bin
""")

        when:
        def exitCode = Main.run(["--local-maven", localRepo.toString(), "--yaml", yamlFile.toString(),
                                 "--cache-dir", cacheDir.toString()] as String[])

        then:
        exitCode == 0
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/precedencetool/1.0.0")
        Files.exists(installedDir.resolve("precedencetool-1.0.0-linux-x86_64.jar"))

        cleanup:
        server?.stop(0)
    }

    def "--silent suppresses info logging while still publishing successfully"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:silenttool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/silenttool-%VERSION%-%OS%-%ARCH%.bin
""")
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.setOut(new PrintStream(captured))

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString(), "--silent"] as String[])

        then:
        exitCode == 0
        captured.toString().isEmpty()
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/silenttool/1.0.0")
        Files.exists(installedDir.resolve("silenttool-1.0.0-linux-x86_64.jar"))

        cleanup:
        System.setOut(originalOut)
        server?.stop(0)
    }

    def "--timestamp prefixes every log line and tags it with the package's group:artifactId:classifier"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:timestamptool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/timestamptool-%VERSION%-%OS%-%ARCH%.bin
""")
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.setOut(new PrintStream(captured))

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString(), "--timestamp"] as String[])

        then:
        exitCode == 0
        def lines = captured.toString().readLines().findAll { !it.isBlank() }
        !lines.isEmpty()
        lines.every { it =~ /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\S* / }
        lines.any { it.contains("[com.joaquimmnetto.test.yaml:timestamptool:1.0.0:linux-x86_64]") }
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/timestamptool/1.0.0")
        Files.exists(installedDir.resolve("timestamptool-1.0.0-linux-x86_64.jar"))

        cleanup:
        System.setOut(originalOut)
        server?.stop(0)
    }

    def "without --verbose, only info-level lines are logged"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:quiettool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/quiettool-%VERSION%-%OS%-%ARCH%.bin
""")
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.setOut(new PrintStream(captured))

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString()] as String[])

        then:
        exitCode == 0
        !captured.toString().contains("Starting fetch")
        !captured.toString().contains("Compiling")
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/quiettool/1.0.0")
        Files.exists(installedDir.resolve("quiettool-1.0.0-linux-x86_64.jar"))

        cleanup:
        System.setOut(originalOut)
        server?.stop(0)
    }

    def "--verbose logs fine-grained breadcrumbs from every pipeline stage while still publishing successfully"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:verbosetool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/verbosetool-%VERSION%-%OS%-%ARCH%.bin
""")
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.setOut(new PrintStream(captured))

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString(), "--verbose"] as String[])

        then:
        exitCode == 0
        def output = captured.toString()
        output.contains("Starting fetch")
        output.contains("is not a convertible archive, using as-is")
        output.contains("Generated pom.xml at")
        output.contains("Compiling 1 java source file(s)")
        output.contains("Installing com.joaquimmnetto.test.yaml:verbosetool")
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/verbosetool/1.0.0")
        Files.exists(installedDir.resolve("verbosetool-1.0.0-linux-x86_64.jar"))

        cleanup:
        System.setOut(originalOut)
        server?.stop(0)
    }

    def "--silent suppresses verbose output too, even when --verbose is also given"() {
        given:
        def server = startBinaryServer()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:silentverbosetool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/silentverbosetool-%VERSION%-%OS%-%ARCH%.bin
""")
        def originalOut = System.out
        def captured = new ByteArrayOutputStream()
        System.setOut(new PrintStream(captured))

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString(), "--silent", "--verbose"] as String[])

        then:
        exitCode == 0
        captured.toString().isEmpty()

        cleanup:
        System.setOut(originalOut)
        server?.stop(0)
    }

    def "reuses a cached download across separate invocations sharing the same --cache-dir"() {
        given:
        def requestCount = new AtomicInteger(0)
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requestCount.incrementAndGet()
            byte[] body = "fake binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:cachedtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: http://127.0.0.1:${server.address.port}/cachedtool-%VERSION%-%OS%-%ARCH%.bin
""")

        when:
        def first = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                              "--cache-dir", cacheDir.toString()] as String[])
        def second = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                               "--cache-dir", cacheDir.toString()] as String[])

        then:
        first == 0
        second == 0
        requestCount.get() == 1
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/cachedtool/1.0.0")
        Files.exists(installedDir.resolve("cachedtool-1.0.0-linux-x86_64.jar"))

        cleanup:
        server?.stop(0)
    }

    def "returns exit code 1 on invalid CLI options or missing YAML file"() {
        given:
        def originalErr = System.err
        def capturedErr = new ByteArrayOutputStream()
        System.setErr(new PrintStream(capturedErr))

        expect:
        Main.run(args as String[]) == 1
        !capturedErr.toString().isBlank()

        cleanup:
        System.setErr(originalErr)

        where:
        args << [
                [],
                ["--yaml", "/nonexistent/path/packages.yaml"],
                ["--unknown"],
                ["--yaml"],
        ]
    }

    def "returns exit code 1 and logs failure summary when a package fails during publishing"() {
        given:
        def badDir = Files.createDirectories(configDir.resolve("bad-package-dir"))
        Files.write(badDir.resolve("other.bin"), "nope".bytes)
        def yamlFile = Files.writeString(configDir.resolve("failing-packages.yaml"), """
packages:
  com.joaquimmnetto.test.yaml:failingtool:
    versions: ["1.0.0"]
    packaging:
      single_binary_pattern: 'does-not-match'
    variant_binaries:
      - os: linux
        arch: x64
        path: ${badDir}
""")
        def originalErr = System.err
        def capturedErr = new ByteArrayOutputStream()
        System.setErr(new PrintStream(capturedErr))

        when:
        def exitCode = Main.run(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(),
                                 "--cache-dir", cacheDir.toString()] as String[])

        then:
        exitCode == 1
        capturedErr.toString().contains("Some packages have failed")
        capturedErr.toString().contains("com.joaquimmnetto.test.yaml:failingtool:1.0.0:linux-x86_64")

        cleanup:
        System.setErr(originalErr)
    }

    private static HttpServer startBinaryServer() {
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            byte[] body = "fake binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()
        server
    }
}
