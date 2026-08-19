package com.github.joaquimmnetto.binarypublisher.logging

import spock.lang.Specification

class LoggerTest extends Specification {

    private static final String ISO_TIMESTAMP_PREFIX = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\S* /

    private final PrintStream originalOut = System.out
    private final PrintStream originalErr = System.err
    private ByteArrayOutputStream out
    private ByteArrayOutputStream err

    def setup() {
        out = new ByteArrayOutputStream()
        err = new ByteArrayOutputStream()
        System.setOut(new PrintStream(out))
        System.setErr(new PrintStream(err))
    }

    def cleanup() {
        System.setOut(originalOut)
        System.setErr(originalErr)
        Logger.configureSilent(false)
        Logger.configureTimestamps(false)
        Logger.configureVerbose(false)
    }

    def "info writes to stdout, not stderr, when not silent"() {
        given:
        Logger.configureSilent(false)

        when:
        Logger.info("hello")

        then:
        out.toString().contains("hello")
        err.toString().isEmpty()
    }

    def "info is suppressed when silent"() {
        given:
        Logger.configureSilent(true)

        when:
        Logger.info("hello")

        then:
        out.toString().isEmpty()
    }

    def "error always writes to stderr, not stdout"() {
        given:
        Logger.configureSilent(silent)

        when:
        Logger.error("boom")

        then:
        err.toString().contains("boom")
        out.toString().isEmpty()

        where:
        silent << [false, true]
    }

    def "info has no timestamp prefix by default"() {
        when:
        Logger.info("hello")

        then:
        out.toString().trim() == "[I] hello"
    }

    def "info is prefixed with an ISO timestamp when enabled"() {
        given:
        Logger.configureTimestamps(true)

        when:
        Logger.info("hello")

        then:
        def line = out.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[I] hello")
    }

    def "error is prefixed with an ISO timestamp when enabled"() {
        given:
        Logger.configureTimestamps(true)

        when:
        Logger.error("boom")

        then:
        def line = err.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[E] boom")
    }

    def "withTag returns a TaggedLogger"() {
        expect:
        Logger.withTag("nodejs") instanceof TaggedLogger
    }

    def "verbose is suppressed by default, even when not silent"() {
        given:
        Logger.configureSilent(false)

        when:
        Logger.verbose("details")

        then:
        out.toString().isEmpty()
    }

    def "verbose writes to stdout once enabled"() {
        given:
        Logger.configureVerbose(true)

        when:
        Logger.verbose("details")

        then:
        out.toString().contains("details")
        err.toString().isEmpty()
    }

    def "verbose is suppressed when silent, even if enabled"() {
        given:
        Logger.configureVerbose(true)
        Logger.configureSilent(true)

        when:
        Logger.verbose("details")

        then:
        out.toString().isEmpty()
    }

    def "verbose is prefixed with an ISO timestamp when enabled"() {
        given:
        Logger.configureVerbose(true)
        Logger.configureTimestamps(true)

        when:
        Logger.verbose("details")

        then:
        def line = out.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[V] details")
    }
}
