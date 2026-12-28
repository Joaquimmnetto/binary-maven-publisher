package com.github.joaquimmnetto.binarypublisher.gradle

import nebula.test.IntegrationTestKitSpec
import org.gradle.testkit.runner.TaskOutcome

import java.nio.file.Files

/**
 * Verifies end-to-end publishing and Gradle consumption using isolated sibling subprojects via
 * {@link IntegrationTestKitSpec} (no raw {@code GradleRunner}).
 */
class BinaryPublisherConsumerSpec extends IntegrationTestKitSpec {

    def "consumer resolves plugin-published artifact via explicit classifier and classifier-free module metadata"() {
        given:
        def repoDir = projectDir.toPath().resolve("build/shared-repo").toAbsolutePath().normalize()
        def hostOsName = System.getProperty("os.name").toLowerCase(Locale.US)
        def hostOsArch = System.getProperty("os.arch").toLowerCase(Locale.US)
        def yamlOs = hostOsName.contains("mac") || hostOsName.contains("darwin") ? "macos"
                : hostOsName.contains("win") ? "windows" : "linux"
        def yamlArch = hostOsArch == "aarch64" ? "arm64" : "x64"
        def expectedClassifier = (yamlOs == "macos" ? "osx" : yamlOs) + "-" + (yamlArch == "arm64" ? "aarch_64" : "x86_64")
        def hostGradleOs = yamlOs == "macos" ? "macos" : yamlOs
        def hostGradleArch = yamlArch == "arm64" ? "aarch64" : "x86-64"

        def binaryFile = Files.write(projectDir.toPath().resolve("greeter-bin"), "greeter payload".bytes)

        addSubproject("publisher", """
            plugins {
                id 'maven-publish'
                id 'com.github.joaquimmnetto.binary-publisher'
            }

            group = 'com.example.consumer'

            publishing {
                repositories {
                    maven {
                        name = 'localRepo'
                        url = uri('${repoDir.toUri()}')
                    }
                }
            }

            binaryPublisher {
                packages {
                    greeter {
                        versions = ['1.0.0']
                        universalVariant = false
                        variant {
                            os = '${yamlOs}'
                            arch = '${yamlArch}'
                            path '${binaryFile.toAbsolutePath()}'
                        }
                    }
                }
            }
        """)

        addSubproject("consumer", """
            import org.gradle.api.attributes.Attribute

            plugins {
                id 'java'
            }

            def nativeOsAttr = Attribute.of('org.gradle.native.operatingSystem', String)
            def nativeArchAttr = Attribute.of('org.gradle.native.architecture', String)
            configurations.configureEach { configuration ->
                if (configuration.canBeResolved) {
                    configuration.attributes {
                        attribute(nativeOsAttr, '${hostGradleOs}')
                        attribute(nativeArchAttr, '${hostGradleArch}')
                    }
                }
            }

            repositories {
                maven {
                    url = uri('${repoDir.toUri()}')
                    metadataSources { gradleMetadata(); mavenPom() }
                }
                mavenCentral()
            }

            configurations {
                explicitJar
            }

            dependencies {
                implementation 'com.example.consumer:greeter:1.0.0'
                explicitJar 'com.example.consumer:greeter:1.0.0:${expectedClassifier}'
            }

            tasks.register('copyResolvedDependency', Copy) {
                from configurations.runtimeClasspath
                into layout.buildDirectory.dir('resolved-runtime')
            }

            tasks.register('copyCompileClasspath', Copy) {
                from configurations.compileClasspath
                into layout.buildDirectory.dir('resolved-compile')
            }

            tasks.register('copyExplicitClassifier', Copy) {
                from configurations.explicitJar
                into layout.buildDirectory.dir('resolved-explicit')
            }
        """)

        when:
        def publishResult = runTasks(":publisher:publishBinaryPackagesToLocalRepoRepository")
        def consumeResult = runTasks(
                ":consumer:copyResolvedDependency",
                ":consumer:copyCompileClasspath",
                ":consumer:copyExplicitClassifier")

        then:
        publishResult.task(":publisher:publishBinaryPackagesToLocalRepoRepository").outcome == TaskOutcome.SUCCESS
        consumeResult.task(":consumer:copyResolvedDependency").outcome == TaskOutcome.SUCCESS
        consumeResult.task(":consumer:copyCompileClasspath").outcome == TaskOutcome.SUCCESS
        consumeResult.task(":consumer:copyExplicitClassifier").outcome == TaskOutcome.SUCCESS

        def consumerBuild = projectDir.toPath().resolve("consumer/build")
        Files.exists(consumerBuild.resolve("resolved-runtime/greeter-1.0.0-${expectedClassifier}.jar"))
        Files.exists(consumerBuild.resolve("resolved-compile/greeter-1.0.0-${expectedClassifier}.jar"))
        Files.exists(consumerBuild.resolve("resolved-explicit/greeter-1.0.0-${expectedClassifier}.jar"))
    }
}
