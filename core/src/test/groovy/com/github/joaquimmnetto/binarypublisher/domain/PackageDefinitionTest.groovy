package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification

class PackageDefinitionTest extends Specification {

    def "withVersions preserves every other field, including universalVariant"() {
        given:
        def constraint = VersionConstraint.parse("[4,latest[")
        def packaging = PackagingSpec.parse([single_binary_pattern: '.*/mytool'])
        def variants = [VariantBinary.fromUrl("linux", "x64", null, "https://example.org/mytool-%VERSION%.bin")]
        def original = new PackageDefinition("com.example", "mytool", ["1.0.0"], variants,
                "octo-org/mytool", true, constraint, packaging, false)

        when:
        def copy = original.withVersions(["1.0.0", "2.0.0"])

        then:
        copy.versions == ["1.0.0", "2.0.0"]
        copy.group == original.group
        copy.artifactId == original.artifactId
        copy.variants == original.variants
        copy.githubRepo == original.githubRepo
        copy.versionsFromGithub == original.versionsFromGithub
        copy.versionConstraint == original.versionConstraint
        copy.packaging == original.packaging
        copy.universalVariant == original.universalVariant
    }
}
