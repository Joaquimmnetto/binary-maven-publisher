package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef
import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint
import groovy.json.JsonSlurper
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.maven.model.io.xpp3.MavenXpp3Reader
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
    Path sourceDir

    def "resolves, packages and builds every package/version/variant declared in the config"() {
        given:
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'mytool', ['1.0.0'], [
                        VariantBinary.fromUrl('linux', 'x64', null, 'https://example.org/mytool-%VERSION%-%OS%-%ARCH%.bin')
                ])
        ])
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        def result = pipeline.buildAll(config)

        then:
        result.errors.isEmpty()
        result.versions.size() == 1
        def v = result.versions[0]
        v.jars.any { it.classifier == 'linux-x86_64' && Files.exists(it.jarPath) }
        v.metadata.present
        def metadata = v.metadata.get()
        Files.exists(metadata.aggregatorPomPath)
        metadata.aggregatorPomPath.text.contains('<packaging>pom</packaging>')
        metadata.gradleModulePath.present
        Files.exists(metadata.gradleModulePath.get())
    }

    def "builds nothing when the config has no resolvable packages"() {
        given:
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'ruby', [], [])
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        result.versions.isEmpty()
        result.errors.isEmpty()
    }

    def "builds two variants of the same package under one artifactId, distinguished only by classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve('multitool-linux'), 'linux'.bytes)
        def windowsBinary = Files.write(sourceDir.resolve('multitool-windows'), 'windows'.bytes)
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'multitool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, linuxBinary.toString()),
                        VariantBinary.fromPath('windows', 'x64', null, windowsBinary.toString()),
                ], null, false, null, null, false)
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        result.errors.isEmpty()
        result.versions.size() == 1
        def v = result.versions[0]
        v.jars*.classifier as Set == ['linux-x86_64', 'windows-x86_64'] as Set
        v.metadata.present
        v.metadata.get().aggregatorPomPath.text.count('<profile>') == 2
        v.metadata.get().gradleModulePath.present
    }

    def "converts a tar.gz binary resource to a nested zip before embedding it in the built jar"() {
        given:
        def tarGz = createTarGz(sourceDir.resolve('mytool.tar.gz'), ['bin/mytool': 'tar.gz payload'.bytes])
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'tarredtool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, tarGz.toString())
                ])
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        def builtJar = result.versions[0].jars.find { it.classifier == 'linux-x86_64' }
        builtJar != null
        Files.exists(builtJar.jarPath)

        new JarFile(builtJar.jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry('tarredtool-linux-x86_64-1.0.0')
            assert resourceEntry != null
            def nestedZipBytes = jar.getInputStream(resourceEntry).bytes
            assert nestedZipBytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[]
            new ZipInputStream(new ByteArrayInputStream(nestedZipBytes)).withCloseable { zipIn ->
                def entry = zipIn.nextEntry
                assert entry.name == 'bin/mytool'
                assert new String(zipIn.bytes) == 'tar.gz payload'
            }
            true
        }
    }

    def "packaging single_binary_pattern extracts one file from a tar.gz and bundles it as a plain executable resource"() {
        given:
        def tarGz = createTarGz(sourceDir.resolve('mytool.tar.gz'), [
                'mytool-1.0.0/bin/mytool': 'binary payload'.bytes,
                'mytool-1.0.0/README.md' : 'docs'.bytes,
        ])
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'singlebinarytool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, tarGz.toString())
                ], null, false, null, new PackagingSpec('.*/bin/mytool', false, [], []))
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        def builtJar = result.versions[0].jars.find { it.classifier == 'linux-x86_64' }
        new JarFile(builtJar.jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry('singlebinarytool-linux-x86_64-1.0.0')
            assert resourceEntry != null
            def bytes = jar.getInputStream(resourceEntry).bytes
            assert !(bytes.length >= 4 && bytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[])
            assert new String(bytes) == 'binary payload'
            true
        }
    }

    def "packaging include_pattern/ignore_base_dir applies at the package root, and a variant's own packaging block overrides it entirely"() {
        given:
        def linuxTarGz = createTarGz(sourceDir.resolve('mytool-linux.tar.gz'), [
                'mytool-1.0.0/bin/tool.bin': 'bin content'.bytes,
                'mytool-1.0.0/bin/tool.exe': 'exe content'.bytes,
                'mytool-1.0.0/README.md'   : 'docs'.bytes,
        ])
        def windowsTarGz = createTarGz(sourceDir.resolve('mytool-windows.tar.gz'), [
                'mytool-1.0.0/bin/tool.exe': 'windows exe content'.bytes,
        ])
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'filteredtool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, linuxTarGz.toString()),
                        VariantBinary.fromPath('windows', 'x64', null, windowsTarGz.toString(),
                                new PackagingSpec('.*/tool\\.exe', false, [], []))
                ], null, false, null, new PackagingSpec(null, true, ['.*/bin/.*\\.bin$'], []))
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        def linuxJar = result.versions[0].jars.find { it.classifier == 'linux-x86_64' }
        def windowsJar = result.versions[0].jars.find { it.classifier == 'windows-x86_64' }

        new JarFile(linuxJar.jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry('filteredtool-linux-x86_64-1.0.0')
            assert resourceEntry != null
            def bytes = jar.getInputStream(resourceEntry).bytes
            assert bytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[]
            new ZipInputStream(new ByteArrayInputStream(bytes)).withCloseable { zipIn ->
                def entry = zipIn.nextEntry
                assert entry.name == 'bin/tool.bin'
                assert new String(zipIn.readAllBytes()) == 'bin content'
                assert zipIn.nextEntry == null
            }
            true
        }

        new JarFile(windowsJar.jarPath.toFile()).withCloseable { jar ->
            def resourceEntry = jar.getEntry('filteredtool-windows-x86_64-1.0.0')
            assert resourceEntry != null
            def bytes = jar.getInputStream(resourceEntry).bytes
            assert !(bytes.length >= 4 && bytes[0..3] == [0x50, 0x4B, 0x03, 0x04] as byte[])
            assert new String(bytes) == 'windows exe content'
            true
        }
    }

    def "resolves versions from GitHub and builds a musl-only variant with POM and empty Gradle module metadata"() {
        given:
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                assert repo == 'octo-org/example-cli'
                ['2.0.11']
            }

            @Override
            Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
                assert repo == 'octo-org/example-cli'
                assert asset.tag == 'v2.0.11'
                assert asset.assetName == 'examplecli-x86_64-unknown-linux-musl'
                Files.createDirectories(destination.parent)
                Files.write(destination, 'examplecli binary'.bytes)
            }
        }
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'examplecli', [], [
                        VariantBinary.fromGithubRelease('linux', 'x64', 'musl',
                                'v%VERSION%/examplecli-x86_64-unknown-linux-musl')
                ], 'octo-org/example-cli', true)
        ])
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(fakeReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, new BinaryDownloadService(), fakeReleaseService))

        when:
        def result = pipeline.buildAll(config)

        then:
        result.errors.isEmpty()
        result.versions.size() == 1
        def v = result.versions[0]
        v.jars*.classifier == ['linux-x86_64-musl']
        v.metadata.present
        Files.exists(v.metadata.get().aggregatorPomPath)
        v.metadata.get().gradleModulePath.empty
    }

    def "a download failure for one variant is logged and does not stop the rest of the run"() {
        given:
        def flakyDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                if (source.toString().contains('brokentool')) {
                    throw new IllegalStateException("failed to download $source: HTTP 404")
                }
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'brokentool', ['1.0.0'], [
                        VariantBinary.fromUrl('linux', 'x64', null, 'https://example.org/brokentool-%VERSION%-%OS%-%ARCH%.bin')
                ]),
                new PackageDefinition('com.example', 'workingtool', ['1.0.0'], [
                        VariantBinary.fromUrl('linux', 'x64', null, 'https://example.org/workingtool-%VERSION%-%OS%-%ARCH%.bin')
                ]),
        ])
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, flakyDownloadService))

        when:
        def result = pipeline.buildAll(config)

        then:
        noExceptionThrown()
        result.versions*.artifactId == ['workingtool']
        result.versions[0].jars.any { it.classifier == 'linux-x86_64' }
    }

    def "a GitHub version-discovery failure for one package is logged and does not stop other packages"() {
        given:
        def flakyReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                throw new IllegalStateException("failed to list releases for ${repo}: HTTP 403")
            }
        }
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'brokengithubtool', [], [
                        VariantBinary.fromGithubRelease('linux', 'x64', null, 'v%VERSION%/brokengithubtool-linux')
                ], 'octo-org/does-not-matter', true),
                new PackageDefinition('com.example', 'workingtool', ['1.0.0'], [
                        VariantBinary.fromUrl('linux', 'x64', null, 'https://example.org/workingtool-%VERSION%-%OS%-%ARCH%.bin')
                ]),
        ])
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(flakyReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        def result = pipeline.buildAll(config)

        then:
        noExceptionThrown()
        result.versions*.artifactId == ['workingtool']
        result.errors.size() == 1
        result.errors[0].packageName == 'com.example:brokengithubtool'
    }

    def "narrows GitHub-discovered versions to a versionConstraint range, building only the versions in range"() {
        given:
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                ['3.9.0', '4.0.0', '4.5.2', '5.0.0', '5.1.0']
            }

            @Override
            Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "binary for ${asset.tag}".bytes)
            }
        }
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'rangedtool', [], [
                        VariantBinary.fromGithubRelease('linux', 'x64', null, 'v%VERSION%/rangedtool-linux')
                ], 'octo-org/rangedtool', true, VersionConstraint.parse('[4,latest['))
        ])
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(fakeReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, new BinaryDownloadService(), fakeReleaseService))

        when:
        def result = pipeline.buildAll(config)

        then:
        result.errors.isEmpty()
        result.versions*.version as Set == ['4.0.0', '4.5.2', '5.0.0'] as Set
    }

    def "skips a package altogether, registering an error, when versionConstraint is declared but a version is not valid semver"() {
        given:
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                ['4.0.0', 'not-a-version']
            }
        }
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "fake binary for ${source}".bytes)
            }
        }
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'nonsemvertool', [], [
                        VariantBinary.fromGithubRelease('linux', 'x64', null, 'v%VERSION%/nonsemvertool-linux')
                ], 'octo-org/nonsemvertool', true, VersionConstraint.parse('[4,latest[')),
                new PackageDefinition('com.example', 'workingtool', ['1.0.0'], [
                        VariantBinary.fromUrl('linux', 'x64', null, 'https://example.org/workingtool-%VERSION%-%OS%-%ARCH%.bin')
                ]),
        ])
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(fakeReleaseService), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        def result = pipeline.buildAll(config)

        then:
        result.errors.size() == 1
        result.errors[0].packageName == 'com.example:nonsemvertool'
        result.versions*.artifactId == ['workingtool']
    }

    def "builds every version of the same package+classifier correctly when processed in parallel"() {
        given:
        def versions = (1..8).collect { "1.0.${it}".toString() }
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'paralleltool', versions, [
                        VariantBinary.fromUrl('linux', 'x64', null, 'https://example.org/paralleltool-%VERSION%-%OS%-%ARCH%.bin')
                ])
        ])
        def fakeDownloadService = new BinaryDownloadService() {
            @Override
            Path download(URI source, Path destination) {
                Files.createDirectories(destination.parent)
                Files.write(destination, "binary for ${source}".bytes)
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                new ResolveGithubVersions(), new ExpandPackageVariants(),
                new FetchVariantBinary(downloadDir, true, fakeDownloadService))

        when:
        def result = pipeline.buildAll(config)

        then:
        result.errors.isEmpty()
        versions.every { version ->
            def built = result.versions.find { it.version == version }
            def jar = built?.jars?.find { it.classifier == 'linux-x86_64' }
            jar != null && new JarFile(jar.jarPath.toFile()).withCloseable { jarFile ->
                def entry = jarFile.getEntry("paralleltool-linux-x86_64-${version}")
                entry != null && jarFile.getInputStream(entry).text ==
                        "binary for https://example.org/paralleltool-${version}-linux-x64.bin"
            }
        }
    }

    def "builds an additive universal classifier bundling every plain os-arch binary, resolvable only by explicit classifier"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve('universaltool-linux'), 'linux'.bytes)
        def windowsBinary = Files.write(sourceDir.resolve('universaltool-windows'), 'windows'.bytes)
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'universaltool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, linuxBinary.toString()),
                        VariantBinary.fromPath('windows', 'x64', null, windowsBinary.toString()),
                ])
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        result.errors.isEmpty()
        def v = result.versions[0]
        def universalJar = v.jars.find { it.classifier == 'universal' }
        universalJar != null
        new JarFile(universalJar.jarPath.toFile()).withCloseable { jar ->
            assert jar.getEntry('universaltool-linux-x86_64-1.0.0') != null
            assert jar.getEntry('universaltool-windows-x86_64-1.0.0') != null
            true
        }

        v.jars.any { it.classifier == 'linux-x86_64' }
        v.jars.any { it.classifier == 'windows-x86_64' }

        def pomModel = v.metadata.get().aggregatorPomPath.toFile()
                .withReader('UTF-8') { new MavenXpp3Reader().read(it) }
        def universalProfile = pomModel.profiles.find { it.id == 'universal' }
        universalProfile != null
        universalProfile.activation.os == null

        def module = new JsonSlurper().parse(v.metadata.get().gradleModulePath.get().toFile())
        !module.variants.any { it.name.toString().toLowerCase().contains('universal') }
    }

    def "skips the universal variant when universal_variant is set to false"() {
        given:
        def linuxBinary = Files.write(sourceDir.resolve('nouniversaltool-linux'), 'linux'.bytes)
        def windowsBinary = Files.write(sourceDir.resolve('nouniversaltool-windows'), 'windows'.bytes)
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'nouniversaltool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, linuxBinary.toString()),
                        VariantBinary.fromPath('windows', 'x64', null, windowsBinary.toString()),
                ], null, false, null, null, false)
        ])

        when:
        def result = new PackagesPipeline(stagingDir, downloadDir).buildAll(config)

        then:
        def v = result.versions[0]
        v.jars*.classifier as Set == ['linux-x86_64', 'windows-x86_64'] as Set
        !v.metadata.get().aggregatorPomPath.text.contains('<id>universal</id>')
    }

    def "keeps staged metadata isolated when two groups share artifactId and version"() {
        given:
        def jarA = Files.write(sourceDir.resolve('shared-a.jar'), 'jar-a'.bytes)
        def jarB = Files.write(sourceDir.resolve('shared-b.jar'), 'jar-b'.bytes)
        def generator = new GenerateVersionMetadata(stagingDir.resolve('version-metadata'))

        when:
        def alpha = generator.generate('com.alpha', 'sharedtool', '1.0.0',
                [new BuiltJar(jarA, null, 'com.alpha', 'sharedtool', '1.0.0', 'linux-x86_64')],
                ['linux-x86_64'] as Set)
        def beta = generator.generate('com.beta', 'sharedtool', '1.0.0',
                [new BuiltJar(jarB, null, 'com.beta', 'sharedtool', '1.0.0', 'linux-x86_64')],
                ['linux-x86_64'] as Set)

        then:
        alpha.present
        beta.present
        alpha.get().aggregatorPomPath != beta.get().aggregatorPomPath
        alpha.get().aggregatorPomPath.text.contains('<groupId>com.alpha</groupId>')
        beta.get().aggregatorPomPath.text.contains('<groupId>com.beta</groupId>')
        alpha.get().gradleModulePath.get() != beta.get().gradleModulePath.get()
        alpha.get().gradleModulePath.get().text.contains('"group": "com.alpha"')
        beta.get().gradleModulePath.get().text.contains('"group": "com.beta"')
    }

    def "preserves valid built jars with empty metadata when metadata generation throws unexpectedly"() {
        given:
        def binary = Files.write(sourceDir.resolve('metaerr'), 'payload'.bytes)
        def config = new PackagesConfig([
                new PackageDefinition('com.example', 'metaerrtool', ['1.0.0'], [
                        VariantBinary.fromPath('linux', 'x64', null, binary.toString())
                ], null, false, null, null, false)
        ])
        def failingMetadataStage = new GenerateVersionMetadata(stagingDir.resolve('version-metadata')) {
            @Override
            Optional generate(String group, String artifactId, String version, List<BuiltJar> builtJars, Set<String> expectedClassifiers) {
                throw new IllegalStateException('metadata boom')
            }
        }
        def pipeline = new PackagesPipeline(stagingDir, downloadDir, null,
                null, null, null, null, null, null, null, null, failingMetadataStage)

        when:
        def result = pipeline.buildAll(config)

        then:
        result.errors.size() == 1
        result.errors[0].packageName == 'com.example:metaerrtool:1.0.0'
        result.versions.size() == 1
        result.versions[0].jars.size() == 1
        result.versions[0].metadata.empty
    }

    def "GenerateVersionMetadata handles null expectedClassifiers and skips missing log when universal jar is present"() {
        given:
        List<String> infoLogs = []
        def logger = com.github.joaquimmnetto.binarypublisher.logging.Logger.of(
                new com.github.joaquimmnetto.binarypublisher.logging.LogBackend() {
                    void info(String message) { infoLogs << message }
                    void verbose(String message) {}
                    void error(String message) {}
                }
        )
        def jar = Files.write(sourceDir.resolve('tool.jar'), 'jar'.bytes)
        def generator = new GenerateVersionMetadata(stagingDir.resolve('version-metadata'), null, null, logger)
        def built = List.of(
                new BuiltJar(jar, null, 'com.example', 'logtool', '1.0.0', 'linux-x86_64'),
                new BuiltJar(jar, null, 'com.example', 'logtool', '1.0.0', 'universal')
        )

        when:
        def fromNull = generator.generate('com.example', 'logtool', '1.0.0', built, null)
        def fromExpected = generator.generate('com.example', 'logtool', '1.0.0', built, ['linux-x86_64'] as Set)

        then:
        fromNull.present
        fromExpected.present
        infoLogs.every { !it.contains('missing:') }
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
