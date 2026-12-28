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
    }

    def "info prints the tag in brackets before the message"() {
        when:
        new Logger().withTag("nodejs").info("hello")

        then:
        out.toString().trim() == "[I] [nodejs] hello"
    }

    def "error prints the tag in brackets before the message, to stderr"() {
        when:
        new Logger().withTag("nodejs").error("boom")

        then:
        err.toString().trim() == "[E] [nodejs] boom"
        out.toString().isEmpty()
    }

    def "info is suppressed when delegate is silent"() {
        when:
        Logger.console(true, false, false).withTag("nodejs").info("hello")

        then:
        out.toString().isEmpty()
    }

    def "error is never suppressed, even when delegate is silent"() {
        when:
        Logger.console(true, false, false).withTag("nodejs").error("boom")

        then:
        err.toString().trim() == "[E] [nodejs] boom"
    }

    def "timestamp is printed before the tag, and the tag before the message"() {
        when:
        Logger.console(false, true, false).withTag("nodejs").info("hello")

        then:
        def line = out.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[I] [nodejs] hello")
    }

    def "verbose prints the tag in brackets before the message, once enabled"() {
        when:
        Logger.console(false, false, true).withTag("nodejs").verbose("details")

        then:
        out.toString().trim() == "[V] [nodejs] details"
    }

    def "verbose is suppressed by default"() {
        when:
        new Logger().withTag("nodejs").verbose("details")

        then:
        out.toString().isEmpty()
    }

    def "rejects null delegate or null tag"() {
        when:
        new TaggedLogger(null, "nodejs")

        then:
        thrown(NullPointerException)

        when:
        new TaggedLogger(new Logger(), null)

        then:
        thrown(NullPointerException)
    }
}
