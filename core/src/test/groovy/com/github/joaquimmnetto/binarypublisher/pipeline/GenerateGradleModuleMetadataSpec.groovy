package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import groovy.json.JsonSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class GenerateGradleModuleMetadataSpec extends Specification {

    @TempDir
    Path outputDir

    @TempDir
    Path workDir

    def "emits java-api and java-runtime variants per classifier"() {
        given:
        def jar = Files.write(workDir.resolve('tool.jar'), 'payload'.bytes)
        def built = [
                new BuiltJar(jar, null, 'com.example', 'mytool', '1.0.0', 'linux-x86_64'),
                new BuiltJar(jar, null, 'com.example', 'mytool', '1.0.0', 'linux-x86_64-musl'),
        ]

        when:
        def modulePath = new GenerateGradleModuleMetadata().generate(built, outputDir)
        def module = new JsonSlurper().parse(modulePath.toFile())

        then:
        module.variants.size() == 2
        module.component.attributes['org.gradle.status'] == 'release'
        !module.component.containsKey('variants')

        def usages = module.variants.collect { it.attributes['org.gradle.usage'] } as Set
        usages == ['java-api', 'java-runtime'] as Set

        def autoApi = module.variants.find {
            it.name == 'linux_x86_64Api' && it.attributes['org.gradle.usage'] == 'java-api'
        }
        autoApi.attributes['org.gradle.native.operatingSystem'] == 'linux'
        autoApi.attributes['org.gradle.dependency.bundling'] == 'external'

        !module.variants.any { it.name.contains('musl') }
    }

    def "excludes the universal classifier from module variants without throwing"() {
        given:
        def jar = Files.write(workDir.resolve('tool.jar'), 'payload'.bytes)
        def built = [
                new BuiltJar(jar, null, 'com.example', 'mytool', '1.0.0', 'linux-x86_64'),
                new BuiltJar(jar, null, 'com.example', 'mytool', '1.0.0', PackageDescription.UNIVERSAL_CLASSIFIER),
        ]

        when:
        def modulePath = new GenerateGradleModuleMetadata().generate(built, outputDir)
        def module = new JsonSlurper().parse(modulePath.toFile())

        then:
        module.variants.size() == 2
        !module.variants.any { it.name.toString().toLowerCase().contains('universal') }
    }

    def "accepts an unmodifiable list of built jars without mutating it"() {
        given:
        def jar = Files.write(workDir.resolve('tool.jar'), 'payload'.bytes)
        def unmodifiable = List.of(
                new BuiltJar(jar, null, 'com.example', 'mytool', '1.0.0', 'windows-x86_64'),
                new BuiltJar(jar, null, 'com.example', 'mytool', '1.0.0', 'linux-x86_64')
        )

        when:
        def modulePath = new GenerateGradleModuleMetadata().generate(unmodifiable, outputDir)
        def module = new JsonSlurper().parse(modulePath.toFile())

        then:
        noExceptionThrown()
        module.variants.size() == 4
        unmodifiable*.classifier == ['windows-x86_64', 'linux-x86_64']
    }
}
