package com.github.joaquimmnetto.binarypublisher.consumer

import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import spock.lang.Shared
import spock.lang.Specification

import java.nio.file.Files
import java.nio.file.Path

/**
 * Proves that an artifact published by our own pipeline is consumable by a REAL Maven build,
 * via explicit classifier, os-maven-plugin, or parent POM with OS-activated profiles.
 */
class MavenConsumerTest extends Specification {

    private static final String GROUP = "com.example.consumer"
    private static final String ARTIFACT_ID = "greeter"
    private static final String VERSION = "1.0.0"
    private static final String EXPLICIT_CLASSIFIER = "demo-classifier"
    private static final String OS_MAVEN_PLUGIN_EXTENSION = """
        <build>
          <extensions>
            <extension>
              <groupId>kr.motd.maven</groupId>
              <artifactId>os-maven-plugin</artifactId>
              <version>1.7.1</version>
            </extension>
          </extensions>
        </build>
    """

    @Shared
    Path publishRepo

    @Shared
    Path stagingDir

    @Shared
    Path mvnExecutable

    @Shared
    Path mavenLocalCache

    @Shared
    String autoDetectedClassifier

    @Shared
    VariantBinary platformYamlVariant

    def setupSpec() {
        publishRepo = Files.createTempDirectory("maven-consumer-publish-repo")
        stagingDir = Files.createTempDirectory("maven-consumer-staging")
        mvnExecutable = MavenDistribution.mvnExecutable()
        mavenLocalCache = MavenDistribution.localRepoCache()
        deleteRecursively(mavenLocalCache.resolve("com/example/consumer"))

        def binaryDir = Files.createTempDirectory("maven-consumer-binary")
        def binary = Files.write(binaryDir.resolve("greeter"), "greeter binary".bytes)

        autoDetectedClassifier = detectOsMavenPluginClassifier()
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

    def "resolves the dependency via an explicit <classifier>"() {
        given:
        def projectDir = Files.createTempDirectory("maven-consumer-explicit")
        def pom = writeConsumerPom(projectDir, EXPLICIT_CLASSIFIER, false)
        def outputDir = projectDir.resolve("resolved")

        when:
        copyDependencies(pom, outputDir)

        then:
        Files.exists(outputDir.resolve("greeter-1.0.0-${EXPLICIT_CLASSIFIER}.jar"))

        cleanup:
        deleteRecursively(projectDir)
    }

    def "VariantBinary classifier normalization matches os-maven-plugin on this host"() {
        expect:
        platformYamlVariant.classifier() == autoDetectedClassifier
    }

    def "resolves the dependency via os-maven-plugin's os.detected.classifier property"() {
        given:
        def projectDir = Files.createTempDirectory("maven-consumer-autodetect")
        def pom = writeConsumerPom(projectDir, '${os.detected.classifier}', true)
        def outputDir = projectDir.resolve("resolved")

        when:
        copyDependencies(pom, outputDir)

        then:
        Files.exists(outputDir.resolve("greeter-1.0.0-${autoDetectedClassifier}.jar"))

        cleanup:
        deleteRecursively(projectDir)
    }

    def "resolves the platform jar via parent aggregator POM without declaring a classifier"() {
        given:
        def projectDir = Files.createTempDirectory("maven-consumer-parent")
        def pom = writeChildWithParentPom(projectDir)
        def outputDir = projectDir.resolve("resolved")

        when:
        copyDependencies(pom, outputDir)

        then:
        Files.exists(outputDir.resolve("greeter-1.0.0-${autoDetectedClassifier}.jar"))

        cleanup:
        deleteRecursively(projectDir)
    }

    private String detectOsMavenPluginClassifier() {
        def projectDir = Files.createTempDirectory("maven-consumer-probe")
        def pom = projectDir.resolve("pom.xml")
        pom.text = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example.consumer</groupId>
              <artifactId>probe</artifactId>
              <version>1.0.0</version>
              ${OS_MAVEN_PLUGIN_EXTENSION}
            </project>
        """
        String output = runMvn(pom, ["org.apache.maven.plugins:maven-help-plugin:3.5.2:evaluate",
                                      "-Dexpression=os.detected.classifier", "-DforceStdout"])
        deleteRecursively(projectDir)
        output.trim()
    }

    private void copyDependencies(Path pom, Path outputDir) {
        runMvn(pom, ["org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy-dependencies",
                     "-DoutputDirectory=${outputDir}"])
    }

    private Path writeConsumerPom(Path projectDir, String classifierExpression, boolean useOsMavenPlugin) {
        def pom = projectDir.resolve("pom.xml")
        pom.text = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <groupId>org.example.consumer</groupId>
              <artifactId>consumer</artifactId>
              <version>1.0.0</version>
              ${useOsMavenPlugin ? OS_MAVEN_PLUGIN_EXTENSION : ""}
              <repositories>
                <repository>
                  <id>local-publish-repo</id>
                  <url>file://${publishRepo}</url>
                </repository>
              </repositories>
              <dependencies>
                <dependency>
                  <groupId>${GROUP}</groupId>
                  <artifactId>${ARTIFACT_ID}</artifactId>
                  <version>${VERSION}</version>
                  <classifier>${classifierExpression}</classifier>
                </dependency>
              </dependencies>
            </project>
        """
        pom
    }

    private Path writeChildWithParentPom(Path projectDir) {
        def pom = projectDir.resolve("pom.xml")
        pom.text = """
            <project>
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>${GROUP}</groupId>
                <artifactId>${ARTIFACT_ID}</artifactId>
                <version>${VERSION}</version>
              </parent>
              <groupId>org.example.consumer</groupId>
              <artifactId>child</artifactId>
              <version>1.0.0</version>
              <repositories>
                <repository>
                  <id>local-publish-repo</id>
                  <url>file://${publishRepo}</url>
                </repository>
              </repositories>
            </project>
        """
        pom
    }

    private String runMvn(Path pom, List<String> goals) {
        List<String> command = ([mvnExecutable.toString(), "-B", "-q",
                                  "-Dmaven.repo.local=${mavenLocalCache}",
                                  "-f", pom.toString()] + goals).collect { it.toString() }
        def process = new ProcessBuilder(command).redirectErrorStream(true).start()
        String output = process.inputStream.text
        int exitCode = process.waitFor()
        if (exitCode != 0) {
            throw new AssertionError("mvn ${goals} failed (exit ${exitCode}):\n${output}")
        }
        output
    }

    private static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return
        }
        Files.walk(root).withCloseable { it.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } }
    }
}
