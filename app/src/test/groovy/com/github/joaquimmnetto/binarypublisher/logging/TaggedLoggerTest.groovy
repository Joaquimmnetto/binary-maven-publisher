package com.github.joaquimmnetto.binarypublisher.logging

import spock.lang.Specification

class TaggedLoggerTest extends Specification {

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

    def "info prints the tag in brackets before the message"() {
        when:
        Logger.withTag("nodejs").info("hello")

        then:
        out.toString().trim() == "[I] [nodejs] hello"
    }

    def "error prints the tag in brackets before the message, to stderr"() {
        when:
        Logger.withTag("nodejs").error("boom")

        then:
        err.toString().trim() == "[E] [nodejs] boom"
        out.toString().isEmpty()
    }

    def "info is suppressed when silent, same as the untagged logger"() {
        given:
        Logger.configureSilent(true)

        when:
        Logger.withTag("nodejs").info("hello")

        then:
        out.toString().isEmpty()
    }

    def "error is never suppressed, even when silent"() {
        given:
        Logger.configureSilent(true)

        when:
        Logger.withTag("nodejs").error("boom")

        then:
        err.toString().trim() == "[E] [nodejs] boom"
    }

    def "timestamp is printed before the tag, and the tag before the message"() {
        given:
        Logger.configureTimestamps(true)

        when:
        Logger.withTag("nodejs").info("hello")

        then:
        def line = out.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[I] [nodejs] hello")
    }

    def "verbose prints the tag in brackets before the message, once enabled"() {
        given:
        Logger.configureVerbose(true)

        when:
        Logger.withTag("nodejs").verbose("details")

        then:
        out.toString().trim() == "[V] [nodejs] details"
    }

    def "verbose is suppressed by default, same as the untagged logger"() {
        when:
        Logger.withTag("nodejs").verbose("details")

        then:
        out.toString().isEmpty()
    }
}
