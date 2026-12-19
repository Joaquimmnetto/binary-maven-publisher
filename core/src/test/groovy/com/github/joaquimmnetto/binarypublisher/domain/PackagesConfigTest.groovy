package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification

class PackagesConfigTest extends Specification {

    private static PackageDefinition pkg(String artifactId, List<String> versions = ["1.0.0"]) {
        new PackageDefinition("com.example", artifactId, versions, [
                VariantBinary.fromUrl("linux", "x64", null, "https://example.org/${artifactId}-%VERSION%-%OS%-%ARCH%.bin")
        ])
    }

    def "diff excludes packages that are value-equal in both configs, even as distinct instances"() {
        given:
        def oldConfig = new PackagesConfig([pkg("toola"), pkg("toolb")], "tok")
        def newConfig = new PackagesConfig([pkg("toola"), pkg("toolb")], "tok")

        expect:
        newConfig.diff(oldConfig).packages.isEmpty()
    }

    def "diff returns only the packages absent from the other config"() {
        given:
        def oldConfig = new PackagesConfig([pkg("toola")], "tok")
        def newConfig = new PackagesConfig([pkg("toola"), pkg("toolb")], "tok")

        when:
        def result = newConfig.diff(oldConfig)

        then:
        result.packages == [pkg("toolb")]
    }

    def "a package whose versions/variants changed is treated as new, even with the same artifactId"() {
        given:
        def oldConfig = new PackagesConfig([pkg("toola", ["1.0.0"])], "tok")
        def newConfig = new PackagesConfig([pkg("toola", ["1.0.0", "2.0.0"])], "tok")

        when:
        def result = newConfig.diff(oldConfig)

        then:
        result.packages == [pkg("toola", ["1.0.0", "2.0.0"])]
    }

    def "diff of an empty config against anything is empty"() {
        given:
        def oldConfig = new PackagesConfig([pkg("toola")], "tok")
        def newConfig = new PackagesConfig([], "tok")

        expect:
        newConfig.diff(oldConfig).packages.isEmpty()
    }

    def "diff against an empty previous config returns every package"() {
        given:
        def oldConfig = new PackagesConfig([], "tok")
        def newConfig = new PackagesConfig([pkg("toola"), pkg("toolb")], "tok")

        expect:
        newConfig.diff(oldConfig).packages == [pkg("toola"), pkg("toolb")]
    }

    def "diff keeps the calling (new) config's own githubToken, not the other config's"() {
        given:
        def oldConfig = new PackagesConfig([pkg("toola")], "old-token")
        def newConfig = new PackagesConfig([pkg("toola"), pkg("toolb")], "new-token")

        expect:
        newConfig.diff(oldConfig).githubToken == "new-token"
    }

    /**
     * Regression test for a bug where the daemon loop fed the *previous diff result* back in as
     * "the last known config" instead of the full config it just read — so anything outside that
     * diff (e.g. a package published two ticks ago, untouched since) would look "new" again the
     * next time an unrelated package changed. This simulates three daemon ticks the same way
     * Main.groovy's loop does: track the full last-read config separately from what gets
     * published each tick.
     */
    def "chained diffs across multiple ticks never resurface a package untouched since an earlier tick"() {
        given:
        def tick0 = new PackagesConfig([pkg("toola")], "tok")

        // Tick 1: "toolb" is added; "toola" is untouched.
        def tick1 = new PackagesConfig([pkg("toola"), pkg("toolb")], "tok")
        def toPublish1 = tick1.diff(tick0)

        // Tick 2: "toolc" is added; "toola" and "toolb" are still untouched.
        def tick2 = new PackagesConfig([pkg("toola"), pkg("toolb"), pkg("toolc")], "tok")
        def toPublish2 = tick2.diff(tick1)

        expect:
        toPublish1.packages == [pkg("toolb")]
        toPublish2.packages == [pkg("toolc")]
        !toPublish2.packages.contains(pkg("toola"))
        !toPublish2.packages.contains(pkg("toolb"))
    }
}
