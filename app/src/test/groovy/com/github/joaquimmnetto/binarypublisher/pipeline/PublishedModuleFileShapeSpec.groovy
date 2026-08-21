package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.consumer.ConsumerTestPublishSupport
import groovy.json.JsonSlurper
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Files
import java.nio.file.Path

class PublishedModuleFileShapeSpec extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path publishRepo

    @TempDir
    Path binary

    def "version metadata module file uses Gradle 1.1 top-level variants"() {
        given:
        Files.write(binary.resolve('tool.bin'), 'payload'.bytes)

        when:
        ConsumerTestPublishSupport.publishClassifiersWithMetadata(
                stagingDir, publishRepo, binary,
                'com.example', 'widget', '2.0.0',
                ['demo-classifier', 'osx-aarch_64'])

        then:
        def modulePath = publishRepo.resolve('com/example/widget/2.0.0/widget-2.0.0.module')
        def module = new JsonSlurper().parse(modulePath.toFile())
        module.component.variants == null
        module.variants*.name == ['osx_aarch_64Api', 'osx_aarch_64Runtime']
    }
}
