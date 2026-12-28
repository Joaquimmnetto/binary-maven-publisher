package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.logging.LogBackend
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import spock.lang.Specification

class ResolveGithubVersionsTest extends Specification {

    def "fills in versions for a package declaring versions: from_github, forwarding the config's token"() {
        given:
        String capturedRepo
        String capturedToken
        def fakeReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                capturedRepo = repo
                capturedToken = token
                ["2.0.11", "2.0.10"]
            }
        }
        def pkg = new PackageDefinition("com.example", "examplecli", [],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/examplecli-linux")],
                "octo-org/example-cli", true)
        def config = new PackagesConfig([pkg], "ghp_exampleToken")

        when:
        def result = new ResolveGithubVersions(fakeReleaseService).resolve(config)

        then:
        result.isSuccess()
        !result.hasErrors()
        result.errors().isEmpty()
        capturedRepo == "octo-org/example-cli"
        capturedToken == "ghp_exampleToken"
        result.value().packages[0].versions == ["2.0.11", "2.0.10"]
        result.value().githubToken == "ghp_exampleToken"
    }

    def "leaves a package with an explicit versions list untouched, even if it also declares a github repo"() {
        given:
        def explodingReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                throw new AssertionError("should not query GitHub for a package with explicit versions")
            }
        }
        def pkg = new PackageDefinition("com.example", "manualtool", ["1.0.0"],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/manualtool-linux")],
                "com.example/manualtool", false)
        def config = new PackagesConfig([pkg])

        when:
        def result = new ResolveGithubVersions(explodingReleaseService).resolve(config)

        then:
        result.isSuccess()
        result.value().packages[0].versions == ["1.0.0"]
    }

    def "prioritizes explicit versions over versionsFromGithub, logging a warning and skipping GitHub"() {
        given:
        def explodingReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                throw new AssertionError("should not query GitHub when explicit versions are present")
            }
        }
        List<String> infoMessages = []
        def logger = Logger.of(new LogBackend() {
            @Override void info(String message) { infoMessages.add(message) }
            @Override void verbose(String message) {}
            @Override void error(String message) {}
        })
        def pkg = new PackageDefinition("com.example", "override", ["1.0.0"],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/override-linux")],
                "com.example/override", true)
        def config = new PackagesConfig([pkg])

        when:
        def result = new ResolveGithubVersions(explodingReleaseService, logger).resolve(config)

        then:
        result.isSuccess()
        result.value().packages[0].versions == ["1.0.0"]
        infoMessages.any { it.contains("Warning:") && it.contains("versionsFromGithub") }
    }

    def "skips GitHub version discovery, logged, when versions: from_github is set but no github repo is configured"() {
        given:
        def explodingReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                throw new AssertionError("should not query GitHub without a repo configured")
            }
        }
        def pkg = new PackageDefinition("com.example", "examplecli", [],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/examplecli-linux")],
                null, true)
        def config = new PackagesConfig([pkg])

        when:
        def result = new ResolveGithubVersions(explodingReleaseService).resolve(config)

        then:
        result.isSuccess()
        result.value().packages[0].versions.isEmpty()
    }

    def "returns an error in Result and leaves a package with no versions, rather than throwing, when GitHub version discovery fails"() {
        given:
        def failingReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                throw new IllegalStateException("failed to list releases for ${repo}: HTTP 403")
            }
        }
        def pkg = new PackageDefinition("com.example", "examplecli", [],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/examplecli-linux")],
                "octo-org/example-cli", true)
        def config = new PackagesConfig([pkg])

        when:
        def result = new ResolveGithubVersions(failingReleaseService).resolve(config)

        then:
        noExceptionThrown()
        !result.isSuccess()
        result.hasErrors()
        result.errors().size() == 1
        result.errors()[0].packageName == "com.example:examplecli"
        result.errors()[0].message.contains("HTTP 403")
        result.value().packages[0].versions.isEmpty()
    }

    def "one package's GitHub failure does not stop another package's versions from resolving"() {
        given:
        def mixedReleaseService = new GithubReleaseService() {
            @Override
            List<String> listReleaseVersions(String repo, String token) {
                if (repo == "octo-org/broken") {
                    throw new IllegalStateException("failed to list releases for ${repo}: HTTP 403")
                }
                ["1.2.3"]
            }
        }
        def brokenPkg = new PackageDefinition("com.example", "brokentool", [],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/brokentool-linux")],
                "octo-org/broken", true)
        def workingPkg = new PackageDefinition("com.example", "workingtool", [],
                [VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/workingtool-linux")],
                "octo-org/working", true)
        def config = new PackagesConfig([brokenPkg, workingPkg])

        when:
        def result = new ResolveGithubVersions(mixedReleaseService).resolve(config)

        then:
        noExceptionThrown()
        result.hasErrors()
        result.errors().size() == 1
        result.errors()[0].packageName == "com.example:brokentool"
        result.value().packages.find { it.artifactId == "brokentool" }.versions.isEmpty()
        result.value().packages.find { it.artifactId == "workingtool" }.versions == ["1.2.3"]
    }
}
