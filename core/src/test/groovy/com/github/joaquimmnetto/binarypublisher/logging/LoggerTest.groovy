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
    }

    def "info writes to stdout, not stderr, when not silent"() {
        when:
        Logger.console(false, false, false).info("hello")

        then:
        out.toString().contains("hello")
        err.toString().isEmpty()
    }

    def "info is suppressed when silent"() {
        when:
        Logger.console(true, false, false).info("hello")

        then:
        out.toString().isEmpty()
    }

    def "error always writes to stderr, not stdout"() {
        when:
        Logger.console(silent, false, false).error("boom")

        then:
        err.toString().contains("boom")
        out.toString().isEmpty()

        where:
        silent << [false, true]
    }

    def "info has no timestamp prefix by default"() {
        when:
        new Logger().info("hello")

        then:
        out.toString().trim() == "[I] hello"
    }

    def "info is prefixed with an ISO timestamp when enabled"() {
        when:
        Logger.console(false, true, false).info("hello")

        then:
        def line = out.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[I] hello")
    }

    def "error is prefixed with an ISO timestamp when enabled"() {
        when:
        Logger.console(false, true, false).error("boom")

        then:
        def line = err.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[E] boom")
    }

    def "withTag returns a TaggedLogger"() {
        expect:
        new Logger().withTag("nodejs") instanceof TaggedLogger
    }

    def "verbose is suppressed by default, even when not silent"() {
        when:
        Logger.console(false, false, false).verbose("details")

        then:
        out.toString().isEmpty()
    }

    def "verbose writes to stdout once enabled"() {
        when:
        Logger.console(false, false, true).verbose("details")

        then:
        out.toString().contains("details")
        err.toString().isEmpty()
    }

    def "verbose is suppressed when silent, even if enabled"() {
        when:
        Logger.console(true, false, true).verbose("details")

        then:
        out.toString().isEmpty()
    }

    def "verbose is prefixed with an ISO timestamp when enabled"() {
        when:
        Logger.console(false, true, true).verbose("details")

        then:
        def line = out.toString().trim()
        line =~ ISO_TIMESTAMP_PREFIX
        line.endsWith("[V] details")
    }

    def "delegates to a custom LogBackend and keeps separate logger instances isolated"() {
        given:
        List<String> eventsA = []
        List<String> eventsB = []
        def loggerA = Logger.of(new LogBackend() {
            void info(String message) { eventsA << "I:${message}" }
            void verbose(String message) { eventsA << "V:${message}" }
            void error(String message) { eventsA << "E:${message}" }
        })
        def loggerB = Logger.of(new LogBackend() {
            void info(String message) { eventsB << "I:${message}" }
            void verbose(String message) { eventsB << "V:${message}" }
            void error(String message) { eventsB << "E:${message}" }
        })
        def silentConsole = Logger.console(true, false, false)

        when:
        loggerA.info("a-info")
        loggerA.verbose("a-verbose")
        loggerB.error("b-error")
        silentConsole.info("ignored")

        then:
        eventsA == ["I:a-info", "V:a-verbose"]
        eventsB == ["E:b-error"]
        out.toString().isEmpty()
        err.toString().isEmpty()
    }

    def "rejects null LogBackend in constructor and factory"() {
        when:
        new Logger((LogBackend) null)

        then:
        thrown(NullPointerException)

        when:
        Logger.of(null)

        then:
        thrown(NullPointerException)
    }
}
