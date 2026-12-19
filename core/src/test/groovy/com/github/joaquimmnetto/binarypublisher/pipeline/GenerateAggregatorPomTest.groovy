package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import org.apache.maven.model.Model
import org.apache.maven.model.io.xpp3.MavenXpp3Reader
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path

class GenerateAggregatorPomTest extends Specification {

    @TempDir
    Path outputDir

    private static Model readPom(Path pomPath) {
        pomPath.toFile().withReader('UTF-8') { new MavenXpp3Reader().read(it) }
    }

    def "writes an OS-activated profile per platform classifier"() {
        when:
        def pomPath = new GenerateAggregatorPom().generate(
                'com.example', 'mytool', '1.0.0', ['linux-x86_64', 'windows-x86_64'], outputDir)
        def model = readPom(pomPath)

        then:
        model.packaging == 'pom'
        model.profiles.size() == 2
        def linuxProfile = model.profiles.find { it.id == 'linux-x86_64' }
        linuxProfile.activation.os.family == 'unix'
        linuxProfile.activation.os.name == 'linux'
        linuxProfile.dependencies[0].classifier == 'linux-x86_64'
    }

    def "gives the universal classifier a manual-only profile instead of routing through PlatformPublication"() {
        when:
        def pomPath = new GenerateAggregatorPom().generate(
                'com.example', 'mytool', '1.0.0',
                ['linux-x86_64', PackageDescription.UNIVERSAL_CLASSIFIER], outputDir)
        def model = readPom(pomPath)

        then:
        model.profiles.size() == 2
        def universalProfile = model.profiles.find { it.id == PackageDescription.UNIVERSAL_CLASSIFIER }
        universalProfile.activation.activeByDefault == false
        universalProfile.activation.os == null
        universalProfile.dependencies[0].classifier == PackageDescription.UNIVERSAL_CLASSIFIER
        universalProfile.dependencies[0].groupId == 'com.example'
        universalProfile.dependencies[0].artifactId == 'mytool'
    }

    def "accepts an unmodifiable list of classifiers without mutating it"() {
        given:
        def unmodifiable = List.of('windows-x86_64', 'linux-x86_64')

        when:
        def pomPath = new GenerateAggregatorPom().generate(
                'com.example', 'mytool', '1.0.0', unmodifiable, outputDir)
        def model = readPom(pomPath)

        then:
        noExceptionThrown()
        model.profiles*.id == ['linux-x86_64', 'windows-x86_64']
        unmodifiable == ['windows-x86_64', 'linux-x86_64']
    }
}
