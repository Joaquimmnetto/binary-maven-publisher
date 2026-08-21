package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication
import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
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
        def published = [
                new PublishedClassifierJar('com.example', 'mytool', '1.0.0', 'linux-x86_64', jar, jar),
                new PublishedClassifierJar('com.example', 'mytool', '1.0.0', 'linux-x86_64-musl', jar, jar),
        ]

        when:
        def modulePath = new GenerateGradleModuleMetadata().generate(published, outputDir)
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
        def published = [
                new PublishedClassifierJar('com.example', 'mytool', '1.0.0', 'linux-x86_64', jar, jar),
                new PublishedClassifierJar('com.example', 'mytool', '1.0.0', PackageDescription.UNIVERSAL_CLASSIFIER, jar, jar),
        ]

        when:
        def modulePath = new GenerateGradleModuleMetadata().generate(published, outputDir)
        def module = new JsonSlurper().parse(modulePath.toFile())

        then:
        module.variants.size() == 2
        !module.variants.any { it.name.toString().toLowerCase().contains('universal') }
    }
}
