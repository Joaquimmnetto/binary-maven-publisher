package org.example.pipeline

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.domain.VariantBinary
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
                [new VariantBinary("linux", "x64", null, null, null, "v%VERSION%/examplecli-linux")],
                "octo-org/example-cli", true)
        def config = new PackagesConfig([pkg], "ghp_exampleToken")

        when:
        def resolved = new ResolveGithubVersions(fakeReleaseService).resolve(config)

        then:
        capturedRepo == "octo-org/example-cli"
        capturedToken == "ghp_exampleToken"
        resolved.packages[0].versions == ["2.0.11", "2.0.10"]
        resolved.githubToken == "ghp_exampleToken"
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
                [new VariantBinary("linux", "x64", null, null, null, "v%VERSION%/manualtool-linux")],
                "com.example/manualtool", false)
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new ResolveGithubVersions(explodingReleaseService).resolve(config)

        then:
        resolved.packages[0].versions == ["1.0.0"]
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
                [new VariantBinary("linux", "x64", null, null, null, "v%VERSION%/examplecli-linux")],
                null, true)
        def config = new PackagesConfig([pkg])

        when:
        def resolved = new ResolveGithubVersions(explodingReleaseService).resolve(config)

        then:
        resolved.packages[0].versions.isEmpty()
    }
}
