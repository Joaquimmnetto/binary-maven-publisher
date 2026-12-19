package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint
import spock.lang.Specification

class FilterPackageVersionsTest extends Specification {

    private static VariantBinary variant() {
        VariantBinary.fromGithubRelease("linux", "x64", null, "v%VERSION%/tool-linux")
    }

    private static PackageDefinition pkg(List<String> versions, VersionConstraint constraint) {
        new PackageDefinition("com.example", "tool", versions, [variant()], "octo-org/tool", true, constraint)
    }

    def "leaves a package with no versionConstraint completely unchanged"() {
        given:
        def original = new PackageDefinition("com.example", "tool", ["1.0.0"], [variant()])
        def config = new PackagesConfig([original])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.errors.isEmpty()
        result.config.packages == [original]
    }

    def "keeps the lower bound but excludes the upper bound for a half-open [lower,latest[ range"() {
        given:
        def versions = ["3.9.0", "4.0.0", "4.5.2", "4.11.3", "5.0.0", "5.0.3", "5.1.0"]
        def config = new PackagesConfig([pkg(versions, VersionConstraint.parse("[4,latest["))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.errors.isEmpty()
        result.config.packages[0].versions == ["4.0.0", "4.5.2", "4.11.3", "5.0.0", "5.0.3"]
    }

    def "includes latest when the upper bound is inclusive"() {
        given:
        def versions = ["4.0.0", "5.0.0", "5.1.0"]
        def config = new PackagesConfig([pkg(versions, VersionConstraint.parse("[4,latest]"))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.config.packages[0].versions == ["4.0.0", "5.0.0", "5.1.0"]
    }

    def "excludes the lower bound itself for an exclusive lower bracket"() {
        given:
        def versions = ["4.0.0", "4.0.1", "5.0.0"]
        def config = new PackagesConfig([pkg(versions, VersionConstraint.parse("]4.0.0,5.0.0]"))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.config.packages[0].versions == ["4.0.1", "5.0.0"]
    }

    def "coerces bare major and major.minor versions and bounds, defaulting missing components to zero"() {
        given:
        def versions = ["3", "4", "4.13", "5"]
        def config = new PackagesConfig([pkg(versions, VersionConstraint.parse("[4,latest["))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.errors.isEmpty()
        result.config.packages[0].versions == ["4", "4.13"]
    }

    def "narrows to a fixed, non-latest range"() {
        given:
        def versions = ["4.1.1", "4.1.2", "4.5.0", "5.0.3", "5.0.4"]
        def config = new PackagesConfig([pkg(versions, VersionConstraint.parse("[4.1.2,5.0.3["))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.config.packages[0].versions == ["4.1.2", "4.5.0"]
    }

    def "drops the whole package and registers an error when a version is not valid semver"() {
        given:
        def versions = ["4.0.0", "not-a-version", "5.0.0"]
        def config = new PackagesConfig([pkg(versions, VersionConstraint.parse("[4,latest["))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.config.packages.isEmpty()
        result.errors.size() == 1
        result.errors[0].packageName == "com.example:tool"
        result.errors[0].message.contains("not-a-version")
    }

    def "drops the whole package and registers an error when a constraint bound is not valid semver"() {
        given:
        def config = new PackagesConfig([pkg(["4.0.0"], VersionConstraint.parse("[not-semver,latest["))])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.config.packages.isEmpty()
        result.errors.size() == 1
        result.errors[0].packageName == "com.example:tool"
    }

    def "one package's invalid semver does not stop another package from being filtered correctly"() {
        given:
        def broken = pkg(["not-a-version"], VersionConstraint.parse("[4,latest["))
        def working = pkg(["4.0.0", "5.0.0"], VersionConstraint.parse("[4,latest["))
        def config = new PackagesConfig([broken, working])

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.errors.size() == 1
        result.config.packages.size() == 1
        result.config.packages[0].versions == ["4.0.0"]
    }

    def "keeps the config's github token"() {
        given:
        def config = new PackagesConfig([pkg(["4.0.0"], VersionConstraint.parse("[4,latest["))], "ghp_token")

        when:
        def result = new FilterPackageVersions().filter(config)

        then:
        result.config.githubToken == "ghp_token"
    }
}
