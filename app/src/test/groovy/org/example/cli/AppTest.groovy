package org.example.cli

import com.sun.net.httpserver.HttpServer
import org.example.logging.Logger
import spock.lang.Specification
import spock.lang.TempDir

import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path

class AppTest extends Specification {
    @TempDir
    Path localRepo

    @TempDir
    Path configDir

    def "publishes every package declared in a --yaml config end-to-end"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            byte[] body = "fake binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()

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
        Main.main(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString()] as String[])

        then:
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/webtool/1.0.0")
        Files.exists(installedDir.resolve("webtool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("webtool-1.0.0.pom"))

        cleanup:
        server?.stop(0)
    }

    def "accepts --local-maven and --yaml in either order"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            byte[] body = "fake binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()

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
        Main.main(["--local-maven", localRepo.toString(), "--yaml", yamlFile.toString()] as String[])

        then:
        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/precedencetool/1.0.0")
        Files.exists(installedDir.resolve("precedencetool-1.0.0-linux-x64.jar"))

        cleanup:
        server?.stop(0)
    }

    def "--silent suppresses info logging while still publishing successfully"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            byte[] body = "fake binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()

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
        Main.main(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(), "--silent"] as String[])

        then:
        captured.toString().isEmpty()

        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/silenttool/1.0.0")
        Files.exists(installedDir.resolve("silenttool-1.0.0-linux-x64.jar"))

        cleanup:
        System.setOut(originalOut)
        Logger.configureSilent(false)
        server?.stop(0)
    }

    def "--timestamp prefixes every log line and tags it with the package's group:artifactId:classifier"() {
        given:
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            byte[] body = "fake binary".bytes
            exchange.sendResponseHeaders(200, body.length)
            exchange.responseBody.withCloseable { it.write(body) }
        }
        server.start()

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
        Main.main(["--yaml", yamlFile.toString(), "--local-maven", localRepo.toString(), "--timestamp"] as String[])

        then:
        def lines = captured.toString().readLines().findAll { !it.isBlank() }
        !lines.isEmpty()
        lines.every { it =~ /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\S* / }
        lines.any { it.contains("[com.joaquimmnetto.test.yaml:timestamptool:linux-x64]") }

        def installedDir = localRepo.resolve("com/joaquimmnetto/test/yaml/timestamptool/1.0.0")
        Files.exists(installedDir.resolve("timestamptool-1.0.0-linux-x64.jar"))

        cleanup:
        System.setOut(originalOut)
        Logger.configureTimestamps(false)
        server?.stop(0)
    }
}
