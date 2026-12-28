package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import spock.lang.Specification

class ExpandPackageVariantsTest extends Specification {

    def "skips packages with no explicit versions"() {
        given:
        def pkg = new PackageDefinition("com.example", "ruby", [],
                [VariantBinary.fromUrl("linux", "x64", null, "https://example.org/ruby-%VERSION%.tar.gz")])
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems.isEmpty()
    }

    def "skips variants with neither a url nor a path"() {
        given:
        def pkg = new PackageDefinition("com.example", "examplecli", ["1.0.0"],
                [VariantBinary.fromUrl("linux", "x64", null, null)])
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems.isEmpty()
    }

    def "expands one work item per version/variant combination that has a usable source"() {
        given:
        def pkg = new PackageDefinition("com.example", "nodejs", ["1.0.0", "2.0.0"],
                [VariantBinary.fromUrl("linux", "x64", null, "https://example.org/nodejs-%VERSION%.tar.gz"),
                 VariantBinary.fromUrl("windows", "x64", null, "https://example.org/nodejs-%VERSION%.zip")])
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems.size() == 4
        workItems.every { it.group == "com.example" && it.artifactId == "nodejs" }
        workItems.collect { it.version } as Set == ["1.0.0", "2.0.0"] as Set
        workItems.collect { it.variant.classifier() } as Set == ["linux-x86_64", "windows-x86_64"] as Set
    }

    def "includes a variant that declares a local path even though it hasn't been checked yet"() {
        given:
        def pkg = new PackageDefinition("com.example", "mytool", ["1.0.0"],
                [VariantBinary.fromPath("linux", "x64", null, "/does/not/exist")])
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        // Whether the local file actually exists is an I/O concern for FetchVariantBinary, not
        // something this pure stage can (or should) check.
        workItems.size() == 1
        workItems[0].variant.local
    }

    def "includes a github_release-only variant, stamping the package's repo and the config's token onto its work item"() {
        given:
        def pkg = new PackageDefinition("com.example", "examplecli", ["2.0.11"],
                [VariantBinary.fromGithubRelease("linux", "x64", "musl", "v%VERSION%/examplecli-x86_64-unknown-linux-musl")],
                "octo-org/example-cli", false)
        def config = new PackagesConfig([pkg], "ghp_exampleToken")

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems.size() == 1
        workItems[0].variant.githubRelease
        workItems[0].githubRepo == "octo-org/example-cli"
        workItems[0].githubToken == "ghp_exampleToken"
    }

    def "stamps the package-root packaging block onto a variant that declares none of its own"() {
        given:
        def packaging = new PackagingSpec(".*/ccache")
        def pkg = new PackageDefinition("com.example", "ccache", ["4.10.2"],
                [VariantBinary.fromUrl("linux", "x64", null, "https://example.org/ccache-%VERSION%.tar.xz")],
                null, false, null, packaging)
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems[0].packaging.is(packaging)
    }

    def "a variant's own packaging block replaces the package root's entirely, rather than merging"() {
        given:
        def rootPackaging = new PackagingSpec(null, true, [], [])
        def variantPackaging = new PackagingSpec(".*/ccache\\.exe")
        def pkg = new PackageDefinition("com.example", "ccache", ["4.10.2"],
                [VariantBinary.fromUrl("windows", "x64", null,
                        "https://example.org/ccache-%VERSION%-windows.zip", variantPackaging)],
                null, false, null, rootPackaging)
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems[0].packaging.is(variantPackaging)
        // The variant's block wholly replaces the root's — the root's ignoreBaseDir is NOT inherited.
        !workItems[0].packaging.ignoreBaseDir
    }

    def "leaves packaging null on a work item when neither the package root nor the variant declares one"() {
        given:
        def pkg = new PackageDefinition("com.example", "mytool", ["1.0.0"],
                [VariantBinary.fromUrl("linux", "x64", null, "https://example.org/mytool-%VERSION%.bin")])
        def config = new PackagesConfig([pkg])

        when:
        def workItems = new ExpandPackageVariants().expand(config)

        then:
        workItems[0].packaging == null
    }
}
