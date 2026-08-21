package com.github.joaquimmnetto.binarypublisher.pipeline

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfigFactory
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

class PackagesPipelineTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path downloadDir

    @TempDir
    Path localRepo

    @TempDir
    Path configDir

    @TempDir
    Path sourceDir

    def "reads, resolves, packages and publishes every package/version/variant declared in the yaml"() {
        given:
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:mytool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/mytool-%VERSION%-%OS%-%ARCH%.bin
''')
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(), new ExpandPackageVariants(), new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
        Files.exists(installedDir.resolve("mytool-1.0.0.module"))
        installedDir.resolve("mytool-1.0.0.pom").text.contains("<packaging>pom</packaging>")
    }

    def "publishes nothing when the config has no resolvable packages"() {
        given:
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:ruby:
''')

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        Files.list(localRepo).withCloseable { it.count() == 0 }
    }

    def "installs two variants of the same package under one artifactId, distinguished only by classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("multitool-linux"), "linux".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("multitool-windows"), "windows".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:multitool:
    versions: ["1.0.0"]
    universal_variant: false
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBinary}
      - os: windows
        arch: x64
        path: ${windowsBinary}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/multitool/1.0.0")
        Files.exists(installedDir.resolve("multitool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0-windows-x86_64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0.pom"))
        Files.exists(installedDir.resolve("multitool-1.0.0.module"))
        installedDir.resolve("multitool-1.0.0.pom").text.count('<profile>') == 2
    }

    def "converts a tar.gz binary resource to a nested zip before embedding it in the published jar"() {
        given:
        def tarGz = createTarGz(sourceDir.resolve("mytool.tar.gz"), ["bin/mytool": "tar.gz payload".bytes])
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:tarredtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        path: ${tarGz}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def jarPath = localRepo.resolve("com/example/tarredtool/1.0.0/tarredtool-1.0.0-linux-x86_64.jar")
        Files.exists(jarPath)

        boolean verified = new JarFile(jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry("tarredtool-linux-x86_64-1.0.0")
            assert resourceEntry != null

            def nestedZipBytes = jar.getInputStream(resourceEntry).bytes
            // The bundled resource must be real zip bytes (BinaryWrapperMain.java's
            // isZipFile() magic-number check is the only signal it uses to decide whether to
            // extract a bundled resource as a folder or install it as a plain executable) —
            // a raw tar.gz would fail that check and be (wrongly) treated as a plain file.
            assert nestedZipBytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[]

            new ZipInputStream(new ByteArrayInputStream(nestedZipBytes)).withCloseable { zipIn ->
                def entry = zipIn.nextEntry
                assert entry.name == "bin/mytool"
                assert new String(zipIn.bytes) == "tar.gz payload"
            }
            true
        }
        verified
    }

    def "packaging single_binary_pattern extracts one file from a tar.gz and bundles it as a plain executable resource"() {
        given:
        def tarGz = createTarGz(sourceDir.resolve("mytool.tar.gz"), [
                "mytool-1.0.0/bin/mytool": "binary payload".bytes,
                "mytool-1.0.0/README.md" : "docs".bytes,
        ])
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:singlebinarytool:
    versions: ["1.0.0"]
    packaging:
      single_binary_pattern: '.*/bin/mytool'
    variant_binaries:
      - os: linux
        arch: x64
        path: ${tarGz}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def jarPath = localRepo.resolve("com/example/singlebinarytool/1.0.0/singlebinarytool-1.0.0-linux-x86_64.jar")
        Files.exists(jarPath)

        boolean verified = new JarFile(jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry("singlebinarytool-linux-x86_64-1.0.0")
            assert resourceEntry != null
            def bytes = jar.getInputStream(resourceEntry).bytes
            // single_binary_pattern bundles a plain executable, not a zip
            assert !(bytes.length >= 4 && bytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[])
            assert new String(bytes) == "binary payload"
            true
        }
        verified
    }

    def "packaging include_pattern/ignore_base_dir applies at the package root, and a variant's own packaging block overrides it entirely"() {
        given:
        def linuxTarGz = createTarGz(sourceDir.resolve("mytool-linux.tar.gz"), [
                "mytool-1.0.0/bin/tool.bin": "bin content".bytes,
                "mytool-1.0.0/bin/tool.exe": "exe content".bytes,
                "mytool-1.0.0/README.md"   : "docs".bytes,
        ])
        def windowsTarGz = createTarGz(sourceDir.resolve("mytool-windows.tar.gz"), [
                "mytool-1.0.0/bin/tool.exe": "windows exe content".bytes,
        ])
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:filteredtool:
    versions: ["1.0.0"]
    packaging:
      ignore_base_dir: true
      include_pattern: ['.*/bin/.*\\.bin\$']
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxTarGz}
      - os: windows
        arch: x64
        path: ${windowsTarGz}
        packaging:
          single_binary_pattern: '.*/tool\\.exe'
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/filteredtool/1.0.0")
        def linuxJar = installedDir.resolve("filteredtool-1.0.0-linux-x86_64.jar")
        def windowsJar = installedDir.resolve("filteredtool-1.0.0-windows-x86_64.jar")
        Files.exists(linuxJar)
        Files.exists(windowsJar)

        boolean linuxVerified = new JarFile(linuxJar.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry("filteredtool-linux-x86_64-1.0.0")
            assert resourceEntry != null
            def bytes = jar.getInputStream(resourceEntry).bytes
            assert bytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[]
            new ZipInputStream(new ByteArrayInputStream(bytes)).withCloseable { zipIn ->
                def entry = zipIn.nextEntry
                assert entry.name == "bin/tool.bin"
                assert new String(zipIn.readAllBytes()) == "bin content"
                assert zipIn.nextEntry == null
            }
            true
        }

        boolean windowsVerified = new JarFile(windowsJar.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry("filteredtool-windows-x86_64-1.0.0")
            assert resourceEntry != null
            def bytes = jar.getInputStream(resourceEntry).bytes
            // the variant's own single_binary_pattern block replaces the package root's entirely —
            // not a zip, unlike the linux variant above
            assert !(bytes.length >= 4 && bytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[])
            assert new String(bytes) == "windows exe content"
            true
        }

        linuxVerified
        windowsVerified
    }

    def "resolves versions from GitHub and publishes a github_release-sourced variant end to end"() {
        given:
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                assert repo == "octo-org/example-cli"
                ["2.0.11"]
            }

            @Override
            Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
                assert repo == "octo-org/example-cli"
                assert asset.tag == "v2.0.11"
                assert asset.assetName == "examplecli-x86_64-unknown-linux-musl"
                Files.createDirectories(destination.parent)
                Files.write(destination, "examplecli binary".bytes)
            }
        }
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:examplecli:
    github: octo-org/example-cli
    versions:
      from_github: true
    variant_binaries:
      - os: linux
        arch: x64
        release: musl
        github_release: v%VERSION%/examplecli-x86_64-unknown-linux-musl
''')
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(fakeReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, new BinaryDownloadService(), fakeReleaseService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/examplecli/2.0.11")
        Files.exists(installedDir.resolve("examplecli-2.0.11-linux-x86_64-musl.jar"))
        Files.exists(installedDir.resolve("examplecli-2.0.11.pom"))
    }

    def "a download failure for one variant is logged and does not stop the rest of the run"() {
        given:
        def flakyDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                if (source.toString().contains("brokentool")) {
                    throw new IllegalStateException("failed to download $source: HTTP 404")
                }
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:brokentool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/brokentool-%VERSION%-%OS%-%ARCH%.bin
  com.example:workingtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/workingtool-%VERSION%-%OS%-%ARCH%.bin
''')
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, flakyDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        noExceptionThrown()
        !Files.exists(localRepo.resolve("com/example/brokentool"))
        Files.exists(localRepo.resolve("com/example/workingtool/1.0.0/workingtool-1.0.0-linux-x86_64.jar"))
    }

    def "a GitHub version-discovery failure for one package is logged and does not stop other packages"() {
        given:
        def flakyReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                throw new IllegalStateException("failed to list releases for ${repo}: HTTP 403")
            }
        }
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:brokengithubtool:
    github: octo-org/does-not-matter
    versions:
      from_github: true
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/brokengithubtool-linux
  com.example:workingtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/workingtool-%VERSION%-%OS%-%ARCH%.bin
''')
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(flakyReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        noExceptionThrown()
        !Files.exists(localRepo.resolve("com/example/brokengithubtool"))
        Files.exists(localRepo.resolve("com/example/workingtool/1.0.0/workingtool-1.0.0-linux-x86_64.jar"))
    }

    def "narrows GitHub-discovered versions to a versionConstraint range, publishing only the versions in range"() {
        given:
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                ["3.9.0", "4.0.0", "4.5.2", "5.0.0", "5.1.0"]
            }

            @Override
            Path downloadAsset(String repo, com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef asset,
                                Path destination, String token) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "binary for ${asset.tag}".bytes)
            }
        }
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:rangedtool:
    github: octo-org/rangedtool
    versions:
      from_github: true
      constraint: '[4,latest['
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/rangedtool-linux
''')
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(fakeReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, new BinaryDownloadService(), fakeReleaseService))

        when:
        def errors = pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        errors.isEmpty()
        def installedDir = localRepo.resolve("com/example/rangedtool")
        // in range, kept
        Files.exists(installedDir.resolve("4.0.0/rangedtool-4.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("4.5.2/rangedtool-4.5.2-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("5.0.0/rangedtool-5.0.0-linux-x86_64.jar"))
        // below the floor, or the excluded latest itself
        !Files.exists(installedDir.resolve("3.9.0"))
        !Files.exists(installedDir.resolve("5.1.0"))
    }

    def "skips a package altogether, registering an error, when versionConstraint is declared but a version is not valid semver"() {
        given:
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                ["4.0.0", "not-a-version"]
            }
        }
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), '''
packages:
  com.example:nonsemvertool:
    github: octo-org/nonsemvertool
    versions:
      from_github: true
      constraint: '[4,latest['
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/nonsemvertool-linux
  com.example:workingtool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/workingtool-%VERSION%-%OS%-%ARCH%.bin
''')
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(fakeReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        def errors = pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        errors.size() == 1
        errors[0].packageName == "com.example:nonsemvertool"
        !Files.exists(localRepo.resolve("com/example/nonsemvertool"))
        Files.exists(localRepo.resolve("com/example/workingtool/1.0.0/workingtool-1.0.0-linux-x86_64.jar"))
    }

    def "installs every version of the same package+classifier correctly when processed in parallel"() {
        given:
        def versions = (1..8).collect { "1.0.${it}" }
        def versionsYaml = versions.collect { "\"${it}\"" }.join(", ")
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:paralleltool:
    versions: [${versionsYaml}]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://example.org/paralleltool-%VERSION%-%OS%-%ARCH%.bin
""")
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "binary for ${source}".bytes)
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, localRepo,
                new ResolveGithubVersions(), new ExpandPackageVariants(), new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        // Every version must install its OWN correct content — not silently overwrite or corrupt
        // another version's build via the shared staging directory their stagingName used to
        // collide on (artifactId+classifier alone, with no version), now that work items run
        // concurrently rather than one at a time.
        versions.every { version ->
            def jarPath = localRepo.resolve("com/example/paralleltool/${version}/paralleltool-${version}-linux-x86_64.jar")
            Files.exists(jarPath) && new JarFile(jarPath.toFile()).withCloseable { jar ->
                def entry = jar.getEntry("paralleltool-linux-x86_64-${version}")
                entry != null && jar.getInputStream(entry).text ==
                        "binary for https://example.org/paralleltool-${version}-linux-x64.bin"
            }
        }
    }

    def "publishes an additive universal classifier bundling every plain os-arch binary, resolvable only by explicit classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("universaltool-linux"), "linux".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("universaltool-windows"), "windows".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:universaltool:
    versions: ["1.0.0"]
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBinary}
      - os: windows
        arch: x64
        path: ${windowsBinary}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/universaltool/1.0.0")
        def universalJarPath = installedDir.resolve("universaltool-1.0.0-universal.jar")
        Files.exists(universalJarPath)

        new JarFile(universalJarPath.toFile()).withCloseable { jar ->
            jar.getEntry("universaltool-linux-x86_64-1.0.0") != null
            jar.getEntry("universaltool-windows-x86_64-1.0.0") != null
        }

        // Additive: the per-platform jars are still published exactly as before.
        Files.exists(installedDir.resolve("universaltool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("universaltool-1.0.0-windows-x86_64.jar"))

        // Manual-only in the aggregator POM (explicit-classifier consumption, no auto-activation)...
        def pomModel = installedDir.resolve("universaltool-1.0.0.pom").toFile()
                .withReader('UTF-8') { new org.apache.maven.model.io.xpp3.MavenXpp3Reader().read(it) }
        def universalProfile = pomModel.profiles.find { it.id == "universal" }
        universalProfile != null
        universalProfile.activation.os == null

        // ...and excluded from Gradle Module Metadata's auto-selectable variants entirely.
        def module = new groovy.json.JsonSlurper().parse(installedDir.resolve("universaltool-1.0.0.module").toFile())
        !module.variants.any { it.name.toString().toLowerCase().contains("universal") }
    }

    def "skips the universal variant when universal_variant is set to false"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve("nouniversaltool-linux"), "linux".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("nouniversaltool-windows"), "windows".bytes)
        def yamlFile = Files.writeString(configDir.resolve("packages.yaml"), """
packages:
  com.example:nouniversaltool:
    versions: ["1.0.0"]
    universal_variant: false
    variant_binaries:
      - os: linux
        arch: x64
        path: ${linuxBinary}
      - os: windows
        arch: x64
        path: ${windowsBinary}
""")

        when:
        new PackagesPipeline(stagingDir, downloadDir, localRepo).publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/nouniversaltool/1.0.0")
        Files.exists(installedDir.resolve("nouniversaltool-1.0.0-linux-x86_64.jar"))
        Files.exists(installedDir.resolve("nouniversaltool-1.0.0-windows-x86_64.jar"))
        !Files.exists(installedDir.resolve("nouniversaltool-1.0.0-universal.jar"))
        !installedDir.resolve("nouniversaltool-1.0.0.pom").text.contains("<id>universal</id>")
    }

    private static Path createTarGz(Path destination, Map<String, byte[]> entries) {
        new GZIPOutputStream(Files.newOutputStream(destination)).withCloseable { gzOut ->
            new TarArchiveOutputStream(gzOut).withCloseable { tarOut ->
                entries.each { name, content ->
                    def entry = new TarArchiveEntry(name)
                    entry.size = content.length
                    tarOut.putArchiveEntry(entry)
                    tarOut.write(content)
                    tarOut.closeArchiveEntry()
                }
            }
        }
        destination
    }
}
