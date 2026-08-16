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
                new ResolveGithubVersions(), new ExpandPackageVariants(), new FetchVariantBinary(downloadDir, fakeDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/mytool/1.0.0")
        Files.exists(installedDir.resolve("mytool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("mytool-1.0.0.pom"))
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
        Files.exists(installedDir.resolve("multitool-1.0.0-linux-x64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0-windows-x64.jar"))
        Files.exists(installedDir.resolve("multitool-1.0.0.pom"))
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
        def jarPath = localRepo.resolve("com/example/tarredtool/1.0.0/tarredtool-1.0.0-linux-x64.jar")
        Files.exists(jarPath)

        boolean verified = new JarFile(jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry("tarredtool-linux-x64-1.0.0")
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
                new FetchVariantBinary(downloadDir, new BinaryDownloadService(), fakeReleaseService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        def installedDir = localRepo.resolve("com/example/examplecli/2.0.11")
        Files.exists(installedDir.resolve("examplecli-2.0.11-linux-x64-musl.jar"))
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
                new FetchVariantBinary(downloadDir, flakyDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        noExceptionThrown()
        !Files.exists(localRepo.resolve("com/example/brokentool"))
        Files.exists(localRepo.resolve("com/example/workingtool/1.0.0/workingtool-1.0.0-linux-x64.jar"))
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
                new FetchVariantBinary(downloadDir, fakeDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        noExceptionThrown()
        !Files.exists(localRepo.resolve("com/example/brokengithubtool"))
        Files.exists(localRepo.resolve("com/example/workingtool/1.0.0/workingtool-1.0.0-linux-x64.jar"))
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
                new ResolveGithubVersions(), new ExpandPackageVariants(), new FetchVariantBinary(downloadDir, fakeDownloadService))

        when:
        pipeline.publishAll(PackagesConfigFactory.read(yamlFile))

        then:
        // Every version must install its OWN correct content — not silently overwrite or corrupt
        // another version's build via the shared staging directory their stagingName used to
        // collide on (artifactId+classifier alone, with no version), now that work items run
        // concurrently rather than one at a time.
        versions.every { version ->
            def jarPath = localRepo.resolve("com/example/paralleltool/${version}/paralleltool-${version}-linux-x64.jar")
            Files.exists(jarPath) && new JarFile(jarPath.toFile()).withCloseable { jar ->
                def entry = jar.getEntry("paralleltool-linux-x64-${version}")
                entry != null && jar.getInputStream(entry).text ==
                        "binary for https://example.org/paralleltool-${version}-linux-x64.bin"
            }
        }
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
