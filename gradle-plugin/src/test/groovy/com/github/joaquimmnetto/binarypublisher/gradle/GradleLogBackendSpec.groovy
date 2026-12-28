package com.github.joaquimmnetto.binarypublisher.gradle

import org.gradle.api.logging.Logger
import org.gradle.testfixtures.ProjectBuilder
import spock.lang.Specification

class GradleLogBackendSpec extends Specification {

    def "maps core log levels to Gradle lifecycle, info, and error"() {
        given:
        def gradleLogger = Mock(Logger)
        def backend = new GradleLogBackend(gradleLogger)

        when:
        backend.info("info message")
        backend.verbose("verbose message")
        backend.error("error message")

        then:
        1 * gradleLogger.lifecycle("info message")
        1 * gradleLogger.info("verbose message")
        1 * gradleLogger.error("error message")
    }

    def "rejects a null Gradle logger"() {
        when:
        new GradleLogBackend(null)

        then:
        thrown(NullPointerException)
    }

    def "resolveGithubTokenProvider falls back from blank GITHUB_TOKEN to GH_TOKEN"() {
        given:
        def project = ProjectBuilder.builder().build()
        def baseProviders = project.providers
        def fakeEnv = ["GITHUB_TOKEN": "   ", "GH_TOKEN": "ghp_fallback"]
        def stubProviders = Spy(baseProviders) {
            environmentVariable(_ as String) >> { String key ->
                baseProviders.provider { fakeEnv[key] }
            }
        }

        when:
        def token = BinaryPublisherPlugin.resolveGithubTokenProvider(stubProviders).getOrNull()

        then:
        token == "ghp_fallback"
    }

    def "resolveGithubTokenProvider returns absent when both tokens are blank"() {
        given:
        def project = ProjectBuilder.builder().build()
        def baseProviders = project.providers
        def fakeEnv = ["GITHUB_TOKEN": "", "GH_TOKEN": "   "]
        def stubProviders = Spy(baseProviders) {
            environmentVariable(_ as String) >> { String key ->
                baseProviders.provider { fakeEnv[key] }
            }
        }

        expect:
        !BinaryPublisherPlugin.resolveGithubTokenProvider(stubProviders).isPresent()
    }
}
