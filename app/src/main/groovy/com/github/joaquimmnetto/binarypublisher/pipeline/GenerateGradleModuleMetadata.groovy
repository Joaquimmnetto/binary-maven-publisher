package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication
import com.github.joaquimmnetto.binarypublisher.domain.PublishedClassifierJar
import groovy.json.JsonOutput

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

/**
 * Generates Gradle Module Metadata ({@code .module}) with {@code java-api} and {@code java-runtime}
 * variants per published classifier so both compile and runtime classpaths can resolve the same jar.
 * The {@link PackageDescription#UNIVERSAL_CLASSIFIER} classifier, if published, is deliberately
 * excluded here — it isn't platform-specific and is meant to be resolved only by an explicit
 * classifier request, never via attribute-based variant auto-selection.
 */
class GenerateGradleModuleMetadata {

    Path generate(List<PublishedClassifierJar> publishedJars, Path outputDir) {
        if (publishedJars.isEmpty()) {
            throw new IllegalArgumentException('publishedJars cannot be empty')
        }
        def first = publishedJars.first()
        String groupId = first.group
        String artifactId = first.artifactId
        String version = first.version

        def variants = publishedJars.sort { it.classifier }
                .findAll { it.classifier != PackageDescription.UNIVERSAL_CLASSIFIER }
                .findAll { jar ->
            PlatformPublication.parse(jar.classifier).autoSelectableOnHost()
        }.collectMany { jar ->
            def platform = PlatformPublication.parse(jar.classifier)
            String fileName = "${artifactId}-${version}-${jar.classifier}.jar"
            long size = Files.size(jar.jar)
            String sha512 = sha512Hex(jar.jar)
            def fileEntry = [
                    name  : fileName,
                    url   : fileName,
                    size  : size,
                    sha512: sha512,
            ]
            String baseName = platform.gradleVariantName()
            [
                    variantEntry(baseName + 'Api', platform.gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_API), fileEntry),
                    variantEntry(baseName + 'Runtime', platform.gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_RUNTIME), fileEntry),
            ]
        }

        if (variants.isEmpty()) {
            throw new IllegalArgumentException('no auto-selectable platform classifiers in publishedJars for Gradle module metadata')
        }

        def module = [
                formatVersion: '1.1',
                component    : [
                        group     : groupId,
                        module    : artifactId,
                        version   : version,
                        attributes: [
                                'org.gradle.status': 'release',
                        ],
                ],
                variants     : variants,
        ]

        Files.createDirectories(outputDir)
        Path modulePath = outputDir.resolve("${artifactId}-${version}.module")
        modulePath.text = JsonOutput.prettyPrint(JsonOutput.toJson(module))
        return modulePath
    }

    private static Map variantEntry(String name, Map attributes, Map fileEntry) {
        [name: name, attributes: attributes, files: [fileEntry]]
    }

    private static String sha512Hex(Path file) {
        MessageDigest digest = MessageDigest.getInstance('SHA-512')
        Files.newInputStream(file).withCloseable { input ->
            byte[] buffer = new byte[8192]
            int read
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read)
            }
        }
        digest.digest().encodeHex().toString()
    }
}
