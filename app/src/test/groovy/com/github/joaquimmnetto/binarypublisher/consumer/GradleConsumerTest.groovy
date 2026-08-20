package com.github.joaquimmnetto.binarypublisher.consumer

import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import org.gradle.testkit.runner.GradleRunner
import spock.lang.Shared
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path

/**
 * Proves that an artifact published by our own pipeline is consumable by a REAL Gradle build,
 * via explicit classifier, osdetector, or classifier-free resolution using Gradle module metadata.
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
    Path stagingDir

    @Shared
    String autoDetectedClassifier

    @Shared
    VariantBinary platformYamlVariant

    def setupSpec() {
        publishRepo = Files.createTempDirectory("gradle-consumer-publish-repo")
        stagingDir = Files.createTempDirectory("gradle-consumer-staging")

        def binaryDir = Files.createTempDirectory("gradle-consumer-binary")
        def binary = Files.write(binaryDir.resolve("greeter"), "greeter binary".bytes)

        autoDetectedClassifier = detectOsdetectorClassifier()
        platformYamlVariant = CurrentPlatformYamlVariant.create()
        assert platformYamlVariant.classifier() == autoDetectedClassifier

        ConsumerTestPublishSupport.publishClassifiersWithMetadata(
                stagingDir, publishRepo, binary, GROUP, ARTIFACT_ID, VERSION,
                [EXPLICIT_CLASSIFIER, autoDetectedClassifier])
    }

    def cleanupSpec() {
        deleteRecursively(publishRepo)
        deleteRecursively(stagingDir)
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

    def "resolves the dependency without a classifier using Gradle module metadata"() {
        given:
        def projectDir = newConsumerProject(null, false)

        when:
        runGradle(projectDir, "copyResolvedDependency")
        runGradle(projectDir, "copyCompileClasspath")

        then:
        Files.exists(projectDir.resolve("build/resolved/greeter-1.0.0-${autoDetectedClassifier}.jar"))
        Files.exists(projectDir.resolve("build/resolved-compile/greeter-1.0.0-${autoDetectedClassifier}.jar"))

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

        String dependencyLine = classifierExpression ?
                "implementation \"${GROUP}:${ARTIFACT_ID}:${VERSION}:${classifierExpression}\"" :
                "implementation \"${GROUP}:${ARTIFACT_ID}:${VERSION}\""

        projectDir.resolve("build.gradle").text = """
            import org.gradle.api.attributes.Attribute

            plugins {
                ${pluginsBlock}
            }

            def nativeOsAttr = Attribute.of('org.gradle.native.operatingSystem', String)
            def nativeArchAttr = Attribute.of('org.gradle.native.architecture', String)
            def hostOsName = System.getProperty('os.name').toLowerCase(Locale.US)
            def hostOsArch = System.getProperty('os.arch').toLowerCase(Locale.US)
            String hostGradleOs = (hostOsName.contains('mac') || hostOsName.contains('darwin')) ? 'macos'
                    : hostOsName.contains('win') ? 'windows' : 'linux'
            String hostGradleArch = hostOsArch == 'aarch64' ? 'aarch64' : 'x86-64'
            configurations.configureEach { configuration ->
                if (configuration.canBeResolved) {
                    configuration.attributes {
                        attribute(nativeOsAttr, hostGradleOs)
                        attribute(nativeArchAttr, hostGradleArch)
                    }
                }
            }

            repositories {
                maven {
                    url = uri("${publishRepo.toUri()}")
                    metadataSources { gradleMetadata(); mavenPom() }
                }
                mavenCentral()
            }

            dependencies {
                ${dependencyLine}
            }

            tasks.register('copyResolvedDependency', Copy) {
                from configurations.runtimeClasspath
                into layout.buildDirectory.dir('resolved')
            }

            tasks.register('copyCompileClasspath', Copy) {
                from configurations.compileClasspath
                into layout.buildDirectory.dir('resolved-compile')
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
                .forwardOutput()
                .build()
    }

    private static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return
        }
        Files.walk(root).withCloseable { it.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
