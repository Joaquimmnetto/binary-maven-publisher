package com.github.joaquimmnetto.binarypublisher.consumer

import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.pipeline.CompileAndJarProject
import com.github.joaquimmnetto.binarypublisher.pipeline.PublishArtifact
import com.github.joaquimmnetto.binarypublisher.pipeline.CreateWrapperProject
import org.gradle.testkit.runner.GradleRunner
import spock.lang.Shared
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path

/**
 * Proves that an artifact published by our own pipeline is consumable by a REAL Gradle build,
 * both via an explicit classifier in the dependency notation and via the real
 * {@code com.google.osdetector} plugin's {@code osdetector.classifier} extension property. The
 * plugin is resolved from the real Gradle Plugin Portal via {@link GradleRunner}.
 */
class GradleConsumerTest extends Specification {

    private static final String OSDETECTOR_VERSION = "1.7.3"
    private static final String GROUP = "com.example.consumer"
    private static final String ARTIFACT_ID = "greeter"
    private static final String VERSION = "1.0.0"
    private static final String EXPLICIT_CLASSIFIER = "demo-classifier"

    @Shared
    Path publishRepo

    @Shared
    String autoDetectedClassifier

    @Shared
    VariantBinary platformYamlVariant

    def setupSpec() {
        publishRepo = Files.createTempDirectory("gradle-consumer-publish-repo")

        def stagingDir = Files.createTempDirectory("gradle-consumer-staging")
        def binaryDir = Files.createTempDirectory("gradle-consumer-binary")
        def binary = Files.write(binaryDir.resolve("greeter"), "greeter binary".bytes)

        packageAndPublish(stagingDir, publishRepo, binary, EXPLICIT_CLASSIFIER)

        autoDetectedClassifier = detectOsdetectorClassifier()
        platformYamlVariant = CurrentPlatformYamlVariant.create()
        assert platformYamlVariant.classifier() == autoDetectedClassifier
        packageAndPublish(stagingDir, publishRepo, binary, platformYamlVariant.classifier())
    }

    private static void packageAndPublish(Path stagingDir, Path publishRepo, Path binary, String classifier) {
        def resolved = new ResolvedPackageBinary(binary, GROUP, ARTIFACT_ID, VERSION, classifier)
        def project = new CreateWrapperProject(stagingDir).crateMavenProject(resolved)
        def jar = new CompileAndJarProject().compile(project)
        new PublishArtifact(publishRepo).publishLocal(jar)
    }

    def cleanupSpec() {
        deleteRecursively(publishRepo)
    }

    def "resolves the dependency via an explicit classifier in the dependency notation"() {
        given:
        def projectDir = newConsumerProject(EXPLICIT_CLASSIFIER, false)

        when:
        runGradle(projectDir, "copyResolvedDependency")

        then:
        Files.exists(projectDir.resolve("build/resolved/greeter-1.0.0-${EXPLICIT_CLASSIFIER}.jar"))

        cleanup:
        deleteRecursively(projectDir)
    }

    def "VariantBinary classifier normalization matches osdetector on this host"() {
        expect:
        platformYamlVariant.classifier() == autoDetectedClassifier
    }

    def "resolves the dependency via com.google.osdetector's classifier extension property"() {
        given:
        def projectDir = newConsumerProject('${osdetector.classifier}', true)

        when:
        runGradle(projectDir, "copyResolvedDependency")

        then:
        Files.exists(projectDir.resolve("build/resolved/greeter-1.0.0-${autoDetectedClassifier}.jar"))

        cleanup:
        deleteRecursively(projectDir)
    }

    private String detectOsdetectorClassifier() {
        def projectDir = Files.createTempDirectory("gradle-consumer-probe")
        writeSettings(projectDir, "probe")
        projectDir.resolve("build.gradle").text = """
            plugins {
                id 'com.google.osdetector' version '${OSDETECTOR_VERSION}'
            }
            tasks.register('printClassifier') {
                doLast { println "CLASSIFIER=" + osdetector.classifier }
            }
        """
        def result = runGradle(projectDir, "printClassifier")
        deleteRecursively(projectDir)
        def line = result.output.readLines().find { it.startsWith("CLASSIFIER=") }
        line.substring("CLASSIFIER=".length()).trim()
    }

    private Path newConsumerProject(String classifierExpression, boolean useOsdetector) {
        def projectDir = Files.createTempDirectory("gradle-consumer-project")
        writeSettings(projectDir, "consumer")

        String pluginsBlock = useOsdetector ?
                "id 'java'\n    id 'com.google.osdetector' version '${OSDETECTOR_VERSION}'" :
                "id 'java'"

        projectDir.resolve("build.gradle").text = """
            plugins {
                ${pluginsBlock}
            }

            repositories {
                maven { url = uri("${publishRepo.toUri()}") }
                mavenCentral()
            }

            dependencies {
                implementation "${GROUP}:${ARTIFACT_ID}:${VERSION}:${classifierExpression}"
            }

            tasks.register('copyResolvedDependency', Copy) {
                from configurations.compileClasspath
                into layout.buildDirectory.dir('resolved')
            }
        """
        projectDir
    }

    private static void writeSettings(Path projectDir, String name) {
        projectDir.resolve("settings.gradle").text = "rootProject.name = '${name}'"
    }

    private static runGradle(Path projectDir, String task) {
        GradleRunner.create()
                .withProjectDir(projectDir.toFile())
                .withArguments(task, "--stacktrace")
                .build()
    }

    private static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return
        }
        Files.walk(root).withCloseable { it.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
