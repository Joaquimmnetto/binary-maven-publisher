package com.github.joaquimmnetto.binarypublisher.gradle

import com.sun.net.httpserver.HttpServer
import groovy.json.JsonOutput
import nebula.test.IntegrationTestKitSpec
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import spock.lang.Unroll

import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BinaryPublisherFunctionalSpec extends IntegrationTestKitSpec {

    private Map<String, String> extraEnv = [:]

    @Override
    GradleRunner createRunner(String... tasks) {
        def runner = super.createRunner(tasks)
        if (!extraEnv.isEmpty()) {
            def env = new HashMap<String, String>(System.getenv())
            env.putAll(extraEnv)
            runner.withEnvironment(env)
        }
        return runner
    }

    def "works standalone without maven-publish, resolves relative paths and maven.repo.local against projectDir, supports late group and property-style packaging inheritance"() {
        given:
        def localRepo = projectDir.toPath().resolve("build/relative-m2").toAbsolutePath().normalize()
        def binDir = Files.createDirectories(projectDir.toPath().resolve("bins"))
        def archivePath = binDir.resolve("mytool-1.0.0.zip")
        new ZipOutputStream(Files.newOutputStream(archivePath)).withCloseable { zos ->
            zos.putNextEntry(new ZipEntry("topdir/bin/mytool"))
            zos.write("#!/bin/sh\necho hi\n".getBytes(StandardCharsets.UTF_8))
            zos.closeEntry()
            zos.putNextEntry(new ZipEntry("topdir/docs/readme.txt"))
            zos.write("docs".getBytes(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        buildFile << """
            plugins {
                id 'com.github.joaquimmnetto.binary-publisher'
            }

            binaryPublisher {
                packages {
                    mytool {
                        versions = ['1.0.0']
                        universalVariant = false
                        packaging.ignoreBaseDir = true
                        packaging.excludePatterns = ['.*/docs/.*']
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path 'bins/mytool-%VERSION%.zip'
                        }
                        variant {
                            os = 'osx'
                            arch = 'arm64'
                            path 'bins/mytool-%VERSION%.zip'
                            packaging.singleBinaryPattern = '.*/mytool'
                        }
                    }
                }
            }

            group = 'com.example.standalone'
        """

        when:
        def tasksResult = runTasks("tasks", "--all")
        def publishResult = runTasks("-Dmaven.repo.local=build/relative-m2", "publishBinaryPackagesToMavenLocal")

        then:
        !tasksResult.output.contains("publish - Publishes")
        publishResult.task(":buildBinaryPackages").outcome == TaskOutcome.SUCCESS
        publishResult.task(":publishBinaryPackagesToMavenLocal").outcome == TaskOutcome.SUCCESS
        def installed = localRepo.resolve("com/example/standalone/mytool/1.0.0")
        def linuxJar = installed.resolve("mytool-1.0.0-linux-x86_64.jar")
        def osxJar = installed.resolve("mytool-1.0.0-osx-aarch_64.jar")
        Files.exists(linuxJar)
        Files.exists(osxJar)
        Files.exists(installed.resolve("mytool-1.0.0.pom"))
        Files.exists(installed.resolve("mytool-1.0.0.module"))

        and: "package-level property-style packaging is inherited by linux variant"
        Set<String> innerEntries = new ZipFile(linuxJar.toFile()).withCloseable { jar ->
            def entry = jar.getEntry("mytool-linux-x86_64-1.0.0")
            assert entry != null
            Set<String> names = [] as Set
            new ZipInputStream(jar.getInputStream(entry)).withCloseable { zis ->
                ZipEntry inner
                while ((inner = zis.nextEntry) != null) {
                    names.add(inner.name)
                }
            }
            return names
        }
        innerEntries == ['bin/mytool'] as Set

        and: "variant-level property-style singleBinaryPattern overrides package packaging"
        String singleBinaryContent = new ZipFile(osxJar.toFile()).withCloseable { jar ->
            def entry = jar.getEntry("mytool-osx-aarch_64-1.0.0")
            assert entry != null
            new String(jar.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8)
        }
        singleBinaryContent == "#!/bin/sh\necho hi\n"
    }

    def "trims leading and trailing whitespace from coordinate and identifier fields"() {
        given:
        def localRepo = projectDir.toPath().resolve("build/trimmed-m2").toAbsolutePath().normalize()
        def bin = Files.write(projectDir.toPath().resolve("padded-bin"), "padded".bytes)
        buildFile << """
            plugins {
                id 'com.github.joaquimmnetto.binary-publisher'
            }

            binaryPublisher {
                packages {
                    padded {
                        group = ' com.example.trimmed '
                        artifactId = ' paddedtool '
                        versions = [' 1.0.0 ']
                        universalVariant = false
                        variant {
                            os = ' linux '
                            arch = ' x64 '
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def result = runTasks("-Dmaven.repo.local=${localRepo}", "publishBinaryPackagesToMavenLocal")

        then:
        result.task(":publishBinaryPackagesToMavenLocal").outcome == TaskOutcome.SUCCESS
        Files.exists(localRepo.resolve("com/example/trimmed/paddedtool/1.0.0/paddedtool-1.0.0-linux-x86_64.jar"))
    }

    def "prioritizes explicit versions over versionsFromGithub with a warning and skips GitHub API calls"() {
        given:
        def localRepo = projectDir.toPath().resolve("build/override-m2").toAbsolutePath().normalize()
        def requestCount = new AtomicInteger(0)
        def server = startGithubServer(requestCount, Collections.synchronizedList([]), 500)
        def bin = Files.write(projectDir.toPath().resolve("override-bin"), "override".bytes)
        buildFile << """
            plugins {
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.override'
            binaryPublisher {
                packages {
                    overridetool {
                        versions = ['1.5.0']
                        versionsFromGithub = true
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def result = runTasks(
                "-Dmaven.repo.local=${localRepo}",
                "-PbinaryPublisher.githubApiBaseUrl=http://127.0.0.1:${server.address.port}",
                "publishBinaryPackagesToMavenLocal")

        then:
        result.task(":publishBinaryPackagesToMavenLocal").outcome == TaskOutcome.SUCCESS
        requestCount.get() == 0
        result.output.contains("Warning:")
        result.output.contains("versionsFromGithub")
        Files.exists(localRepo.resolve("com/example/override/overridetool/1.5.0/overridetool-1.5.0-linux-x86_64.jar"))

        cleanup:
        server?.stop(0)
    }

    def "discovers publishing.repositories passively, skips mavenLocal, delegates targetRepository MavenLocal, and does not hook native publish"() {
        given:
        def localRepo = projectDir.toPath().resolve("build/test-m2").toAbsolutePath().normalize()
        def remoteRepo = projectDir.toPath().resolve("build/remote-repo").toAbsolutePath().normalize()
        def bin = Files.write(projectDir.toPath().resolve("tool-bin"), "binary".bytes)
        buildFile << """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }

            group = 'com.example.passive'

            publishing {
                repositories {
                    mavenLocal()
                    maven {
                        name = 'my-staging.repo'
                        url = uri('${remoteRepo.toUri()}')
                    }
                }
            }

            binaryPublisher {
                targetRepository = 'MavenLocal'
                packages {
                    tool {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def tasksResult = runTasks("tasks", "--all")
        def nativePublish = runTasks("-Dmaven.repo.local=${localRepo}", "publishToMavenLocal")
        def conveniencePublish = runTasks("-Dmaven.repo.local=${localRepo}", "publishBinaryPackages")
        def remotePublish = runTasks("publishBinaryPackagesToMyStagingRepoRepository")

        then:
        !tasksResult.output.contains("publishBinaryPackagesToMavenLocalRepository")
        tasksResult.output.contains("publishBinaryPackagesToMyStagingRepoRepository")
        nativePublish.task(":buildBinaryPackages") == null
        conveniencePublish.task(":publishBinaryPackagesToMavenLocal").outcome == TaskOutcome.SUCCESS
        Files.exists(localRepo.resolve("com/example/passive/tool/1.0.0/tool-1.0.0-linux-x86_64.jar"))
        remotePublish.task(":publishBinaryPackagesToMyStagingRepoRepository").outcome == TaskOutcome.SUCCESS
        Files.exists(remoteRepo.resolve("com/example/passive/tool/1.0.0/tool-1.0.0-linux-x86_64.jar"))
    }

    def "fails clearly on sanitized repository task-name collision and empty sanitized name"() {
        given:
        buildFile << """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            publishing {
                repositories {
                    maven { name = 'my-repo'; url = uri('https://example.invalid/a') }
                    maven { name = 'my_repo'; url = uri('https://example.invalid/b') }
                }
            }
        """

        when:
        def collision = runTasksAndFail("tasks")

        then:
        collision.output.contains("collision")
        collision.output.contains("my-repo")
        collision.output.contains("my_repo")

        when:
        buildFile.text = """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            publishing {
                repositories {
                    maven { name = '---'; url = uri('https://example.invalid/a') }
                }
            }
        """
        def emptyName = runTasksAndFail("tasks")

        then:
        emptyName.output.contains("empty task name segment")
    }

    def "enforces allowInsecureProtocol on plaintext http repositories"() {
        given:
        def bin = Files.write(projectDir.toPath().resolve("http-bin"), "binary".bytes)
        def server = startUploadServer([:])
        def repoUrl = "http://127.0.0.1:${server.address.port}/repo"
        buildFile << """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.http'
            publishing {
                repositories {
                    maven {
                        name = 'insecureRepo'
                        url = uri('${repoUrl}')
                    }
                }
            }
            binaryPublisher {
                targetRepository = 'insecureRepo'
                packages {
                    httptool {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def rejected = runTasksAndFail("publishBinaryPackages")

        then:
        rejected.output.contains("allowInsecureProtocol")

        when:
        buildFile.text = buildFile.text.replace(
                "url = uri('${repoUrl}')",
                "allowInsecureProtocol = true\nurl = uri('${repoUrl}')")
        def allowed = runTasks("publishBinaryPackages")

        then:
        allowed.task(":publishBinaryPackagesToInsecureRepoRepository").outcome == TaskOutcome.SUCCESS

        cleanup:
        server?.stop(0)
    }

    def "discovers GitHub versions strictly at task time with blank GITHUB_TOKEN fallback to GH_TOKEN and trailing-slash normalization"() {
        given:
        def requestCount = new AtomicInteger(0)
        List<String> authHeaders = Collections.synchronizedList([])
        def remoteRepo = projectDir.toPath().resolve("build/gh-remote").toAbsolutePath().normalize()
        def server = startGithubServer(requestCount, authHeaders, 200)
        def apiBase = "http://127.0.0.1:${server.address.port}/"
        extraEnv = ["GITHUB_TOKEN": "", "GH_TOKEN": "ghp_from_gh_token"]
        buildFile << """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.gh'
            publishing {
                repositories {
                    maven {
                        name = 'localOut'
                        url = uri('${remoteRepo.toUri()}')
                    }
                }
            }
            binaryPublisher {
                targetRepository = 'localOut'
                packages {
                    ghtool {
                        githubRepo = 'octo/ghtool'
                        versionsFromGithub = true
                        versionConstraint = '[2.0.0,3.0.0['
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            githubRelease 'v%VERSION%/ghtool-linux'
                        }
                    }
                }
            }
        """

        when:
        def tasksRun = runTasks("tasks", "-PbinaryPublisher.githubApiBaseUrl=${apiBase}")

        then:
        tasksRun.task(":tasks").outcome == TaskOutcome.SUCCESS
        requestCount.get() == 0

        when:
        def publishRun = runTasks("publishBinaryPackages", "-PbinaryPublisher.githubApiBaseUrl=${apiBase}")

        then:
        publishRun.task(":publishBinaryPackagesToLocalOutRepository").outcome == TaskOutcome.SUCCESS
        requestCount.get() > 0
        authHeaders.size() == requestCount.get()
        authHeaders.every { it == "Bearer ghp_from_gh_token" }
        Files.exists(remoteRepo.resolve("com/example/gh/ghtool/2.1.0/ghtool-2.1.0-linux-x86_64.jar"))
        !Files.exists(remoteRepo.resolve("com/example/gh/ghtool/1.9.0/ghtool-1.9.0-linux-x86_64.jar"))

        cleanup:
        extraEnv = [:]
        server?.stop(0)
    }

    def "fails fast when GitHub API returns an error or when one package builds zero versions"() {
        given:
        def requestCount = new AtomicInteger(0)
        def server = startGithubServer(requestCount, Collections.synchronizedList([]), 500)
        def bin = Files.write(projectDir.toPath().resolve("ok-bin"), "ok".bytes)
        buildFile << """
            plugins {
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.fail'
            binaryPublisher {
                packages {
                    broken {
                        githubRepo = 'octo/broken'
                        versionsFromGithub = true
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            githubRelease 'v%VERSION%/broken-linux'
                        }
                    }
                    working {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def ghFail = runTasksAndFail("buildBinaryPackages", "-PbinaryPublisher.githubApiBaseUrl=http://127.0.0.1:${server.address.port}")

        then:
        ghFail.output.contains("HTTP 500")

        cleanup:
        server?.stop(0)
    }

    def "fails fast when one package in a multi-package build yields zero built versions"() {
        given:
        def requestCount = new AtomicInteger(0)
        def server = startGithubServer(requestCount, Collections.synchronizedList([]), 200)
        def bin = Files.write(projectDir.toPath().resolve("ok-bin"), "ok".bytes)
        buildFile << """
            plugins {
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.empty'
            binaryPublisher {
                packages {
                    unmatched {
                        githubRepo = 'octo/ghtool'
                        versionsFromGithub = true
                        versionConstraint = '[9.0.0,10.0.0['
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            githubRelease 'v%VERSION%/ghtool-linux'
                        }
                    }
                    working {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def result = runTasksAndFail("buildBinaryPackages", "-PbinaryPublisher.githubApiBaseUrl=http://127.0.0.1:${server.address.port}")

        then:
        result.output.contains("No versions were built for binary package(s): com.example.empty:unmatched")

        cleanup:
        server?.stop(0)
    }

    def "ignores non-PasswordCredentials repos on unrelated tasks and fails clearly when invoked"() {
        given:
        def bin = Files.write(projectDir.toPath().resolve("hdr-bin"), "bin".bytes)
        buildFile << """
            import org.gradle.api.credentials.HttpHeaderCredentials
            import org.gradle.authentication.http.HttpHeaderAuthentication

            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.hdr'
            publishing {
                repositories {
                    maven {
                        name = 'headerRepo'
                        url = uri('https://example.invalid/repo')
                        credentials(HttpHeaderCredentials) {
                            name = 'Private-Token'
                            value = 'secret'
                        }
                        authentication {
                            header(HttpHeaderAuthentication)
                        }
                    }
                }
            }
            binaryPublisher {
                packages {
                    tool {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        expect:
        runTasks("tasks", "--all").task(":tasks").outcome == TaskOutcome.SUCCESS

        when:
        def fail = runTasksAndFail("publishBinaryPackagesToHeaderRepoRepository")

        then:
        fail.output.contains("unsupported credentials")
    }

    @Unroll
    def "fails clearly when targetRepository is #label under configuration cache"() {
        given:
        buildFile << """
            plugins {
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            binaryPublisher {
                ${configLine}
            }
        """

        when:
        def result = runTasksAndFail("publishBinaryPackages", "--configuration-cache")

        then:
        result.output.contains("binaryPublisher.targetRepository is not set")
        !result.output.contains("Configuration cache problems")

        where:
        label   | configLine
        "unset" | ""
        "blank" | "targetRepository = '   '"
    }

    def "supports Kotlin DSL end-to-end build and publish"() {
        given:
        def remoteRepo = projectDir.toPath().resolve("build/kts-repo").toAbsolutePath().normalize()
        def bin = Files.write(projectDir.toPath().resolve("kts-bin"), "kts".bytes)
        buildFile.delete()
        def ktsBuild = projectDir.toPath().resolve("build.gradle.kts")
        Files.writeString(ktsBuild, """
            plugins {
                `maven-publish`
                id("com.github.joaquimmnetto.binary-publisher")
            }

            group = "com.example.kts"

            publishing {
                repositories {
                    maven {
                        name = "ktsRepo"
                        url = uri("${remoteRepo.toUri()}")
                    }
                }
            }

            binaryPublisher {
                targetRepository.set("ktsRepo")
                packages {
                    register("ktstool") {
                        versions.set(listOf("1.0.0"))
                        universalVariant.set(false)
                        variant {
                            os.set("linux")
                            arch.set("x64")
                            path("${bin.toAbsolutePath()}")
                        }
                    }
                }
            }
        """)

        when:
        def result = runTasks("publishBinaryPackages")

        then:
        result.task(":publishBinaryPackagesToKtsRepoRepository").outcome == TaskOutcome.SUCCESS
        Files.exists(remoteRepo.resolve("com/example/kts/ktstool/1.0.0/ktstool-1.0.0-linux-x86_64.jar"))
    }

    @Unroll
    def "rejects invalid configuration: #label"() {
        given:
        buildFile << script

        when:
        def result = runTasksAndFail(taskToRun)

        then:
        result.output.contains(expectedError)

        where:
        label | taskToRun | expectedError | script
        "unknown targetRepository" | "tasks" | "was not found in publishing.repositories" | """
            plugins { id 'maven-publish'; id 'com.github.joaquimmnetto.binary-publisher' }
            binaryPublisher { targetRepository = 'missing' }
        """
        "missing remote URL" | "publishBinaryPackagesToNoUrlRepoRepository" | "no URL is configured" | """
            plugins { id 'maven-publish'; id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            def localBin = file('dummy-bin')
            localBin.text = 'bin'
            publishing { repositories { maven { name = 'noUrlRepo' } } }
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant { os = 'linux'; arch = 'x64'; path localBin.absolutePath }
                    }
                }
            }
        """
        "missing group" | "buildBinaryPackages" | "non-blank group" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "duplicate group:artifactId" | "buildBinaryPackages" | "Duplicate binaryPublisher package coordinate" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.dup'
            binaryPublisher {
                packages {
                    one {
                        artifactId = 'same'
                        versions = ['1.0.0']
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                    two {
                        artifactId = 'same'
                        versions = ['2.0.0']
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "empty variants" | "buildBinaryPackages" | "at least one variant" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher { packages { t { versions = ['1.0.0'] } } }
        """
        "blank path" | "buildBinaryPackages" | "path cannot be blank" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { os = 'linux'; arch = 'x64'; path '   ' }
                    }
                }
            }
        """
        "blank url" | "buildBinaryPackages" | "URL template cannot be blank" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { os = 'linux'; arch = 'x64'; url '   ' }
                    }
                }
            }
        """
        "blank version entry" | "buildBinaryPackages" | "blank version entry" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0', '   ']
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "conflicting path and url" | "buildBinaryPackages" | "not both or neither" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { os = 'linux'; arch = 'x64'; path '/tmp/a'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "githubRelease without githubRepo" | "buildBinaryPackages" | "must declare githubRepo" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { os = 'linux'; arch = 'x64'; githubRelease 'v%VERSION%/t' }
                    }
                }
            }
        """
        "versionsFromGithub without githubRepo" | "buildBinaryPackages" | "must declare githubRepo" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versionsFromGithub = true
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "mutually exclusive packaging" | "buildBinaryPackages" | "mutually exclusive" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        packaging {
                            singleBinaryPattern = '**/t'
                            includePatterns = ['bin/**']
                        }
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "targetRepository without maven-publish" | "publishBinaryPackages" | "maven-publish" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            binaryPublisher { targetRepository = 'myRepo' }
        """
        "invalid versionConstraint syntax" | "buildBinaryPackages" | "not a valid range" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        versionConstraint = 'not-a-constraint'
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "missing versions" | "buildBinaryPackages" | "must declare versions" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "missing os" | "buildBinaryPackages" | "must declare a non-blank os" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "missing arch" | "buildBinaryPackages" | "must declare a non-blank arch" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        variant { os = 'linux'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
        "property-style mutually exclusive packaging" | "buildBinaryPackages" | "mutually exclusive" | """
            plugins { id 'com.github.joaquimmnetto.binary-publisher' }
            group = 'com.example.v'
            binaryPublisher {
                packages {
                    t {
                        versions = ['1.0.0']
                        packaging.singleBinaryPattern = '**/t'
                        packaging.includePatterns = ['bin/**']
                        variant { os = 'linux'; arch = 'x64'; url 'https://example.invalid/t' }
                    }
                }
            }
        """
    }

    @Unroll
    def "publishes over authenticated HTTP with configuration cache reuse on Gradle #targetGradleVersion"() {
        given:
        gradleVersion = targetGradleVersion
        Map<String, byte[]> uploads = new ConcurrentHashMap<>()
        def server = startUploadServer(uploads)
        def bin = Files.write(projectDir.toPath().resolve("matrix-bin"), "matrix".bytes)
        def expectedAuth = "Basic " + Base64.encoder.encodeToString("ci:s3cr3t".getBytes(StandardCharsets.UTF_8))
        buildFile << """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }
            group = 'com.example.matrix'
            publishing {
                repositories {
                    maven {
                        name = 'matrixRepo'
                        url = uri('http://127.0.0.1:${server.address.port}/maven')
                        allowInsecureProtocol = true
                        credentials {
                            username = providers.gradleProperty('repoUser').orNull
                            password = providers.gradleProperty('repoPass').orNull
                        }
                    }
                }
            }
            binaryPublisher {
                targetRepository = 'matrixRepo'
                packages {
                    matrixtool {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = 'linux'
                            arch = 'x64'
                            path '${bin.toAbsolutePath()}'
                        }
                    }
                }
            }
        """

        when:
        def first = runTasks("publishBinaryPackages", "--configuration-cache", "-PrepoUser=ci", "-PrepoPass=s3cr3t")
        def firstUploads = new HashSet<String>(uploads.keySet())
        uploads.clear()
        def second = runTasks("publishBinaryPackages", "--configuration-cache", "-PrepoUser=ci", "-PrepoPass=s3cr3t")

        then:
        first.task(":publishBinaryPackagesToMatrixRepoRepository").outcome == TaskOutcome.SUCCESS
        firstUploads.contains("/maven/com/example/matrix/matrixtool/1.0.0/matrixtool-1.0.0-linux-x86_64.jar")
        firstUploads.contains("/maven/com/example/matrix/matrixtool/1.0.0/matrixtool-1.0.0.pom")
        firstUploads.contains("/maven/com/example/matrix/matrixtool/1.0.0/matrixtool-1.0.0.module")
        firstUploads.contains("__AUTH__:" + expectedAuth)

        second.task(":publishBinaryPackagesToMatrixRepoRepository").outcome == TaskOutcome.SUCCESS
        second.output.contains("Reusing configuration cache.")
        uploads.containsKey("/maven/com/example/matrix/matrixtool/1.0.0/matrixtool-1.0.0-linux-x86_64.jar")
        uploads.containsKey("/maven/com/example/matrix/matrixtool/1.0.0/matrixtool-1.0.0.pom")
        uploads.containsKey("/maven/com/example/matrix/matrixtool/1.0.0/matrixtool-1.0.0.module")
        uploads.containsKey("__AUTH__:" + expectedAuth)

        cleanup:
        server?.stop(0)

        where:
        targetGradleVersion << ["9.6.1", "8.14"]
    }

    private static HttpServer startUploadServer(Map<String, byte[]> uploads) {
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                String auth = exchange.requestHeaders.getFirst("Authorization")
                if (auth != null) {
                    uploads["__AUTH__:" + auth] = new byte[0]
                }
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
        return server
    }

    private static HttpServer startGithubServer(AtomicInteger requestCount, List<String> authHeaders, int status) {
        def server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                requestCount.incrementAndGet()
                authHeaders.add(exchange.requestHeaders.getFirst("Authorization"))
                if (status >= 400) {
                    exchange.sendResponseHeaders(status, -1)
                    return
                }
                String path = exchange.requestURI.path
                if (path == "/repos/octo/ghtool/releases") {
                    byte[] body = JsonOutput.toJson([
                            [tag_name: "v1.9.0", draft: false, prerelease: false],
                            [tag_name: "v2.1.0", draft: false, prerelease: false],
                    ]).getBytes(StandardCharsets.UTF_8)
                    exchange.sendResponseHeaders(200, body.length)
                    exchange.responseBody.withCloseable { it.write(body) }
                } else if (path == "/repos/octo/ghtool/releases/tags/v2.1.0") {
                    byte[] body = JsonOutput.toJson([
                            assets: [[id: 77, name: "ghtool-linux"]]
                    ]).getBytes(StandardCharsets.UTF_8)
                    exchange.sendResponseHeaders(200, body.length)
                    exchange.responseBody.withCloseable { it.write(body) }
                } else if (path == "/repos/octo/ghtool/releases/assets/77") {
                    byte[] body = "gh-binary".getBytes(StandardCharsets.UTF_8)
                    exchange.sendResponseHeaders(200, body.length)
                    exchange.responseBody.withCloseable { it.write(body) }
                } else {
                    exchange.sendResponseHeaders(404, -1)
                }
            } finally {
                exchange.close()
            }
        }
        server.start()
        return server
    }
}
