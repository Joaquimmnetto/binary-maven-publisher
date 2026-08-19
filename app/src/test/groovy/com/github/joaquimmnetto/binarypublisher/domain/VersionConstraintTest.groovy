package com.github.joaquimmnetto.binarypublisher.domain

import spock.lang.Specification

class VersionConstraintTest extends Specification {

    def "parses a half-open range with an inclusive lower bound and exclusive upper bound"() {
        when:
        def constraint = VersionConstraint.parse("[4.1.2,5.0.3[")

        then:
        constraint.lowerBound == "4.1.2"
        constraint.lowerInclusive
        constraint.upperBound == "5.0.3"
        !constraint.upperInclusive
        !constraint.upperLatest
    }

    def "parses a half-open range with an exclusive lower bound and inclusive upper bound"() {
        when:
        def constraint = VersionConstraint.parse("]4.1.2,5.0.3]")

        then:
        !constraint.lowerInclusive
        constraint.upperInclusive
    }

    def "parses a fully closed range"() {
        when:
        def constraint = VersionConstraint.parse("[4.1.2,5.0.3]")

        then:
        constraint.lowerInclusive
        constraint.upperInclusive
    }

    def "parses a fully open range"() {
        when:
        def constraint = VersionConstraint.parse("]4.1.2,5.0.3[")

        then:
        !constraint.lowerInclusive
        !constraint.upperInclusive
    }

    def "recognizes the latest keyword as the upper bound, case-insensitively"() {
        when:
        def constraint = VersionConstraint.parse("[4,LATEST[")

        then:
        constraint.upperBound == "LATEST"
        constraint.upperLatest
    }

    def "tolerates surrounding whitespace around bounds"() {
        when:
        def constraint = VersionConstraint.parse("[ 4.1.2 , 5.0.3 [")

        then:
        constraint.lowerBound == "4.1.2"
        constraint.upperBound == "5.0.3"
    }

    def "keeps the raw string for error messages"() {
        expect:
        VersionConstraint.parse("[4,latest[").raw == "[4,latest["
    }

    def "throws on a malformed range"() {
        when:
        VersionConstraint.parse(malformed)

        then:
        thrown(IllegalArgumentException)

        where:
        malformed << ["4.1.2,5.0.3", "(4.1.2,5.0.3]", "[4.1.2;5.0.3]", "[4.1.2,5.0.3", "not a range"]
    }

    def "two constraints parsed from the same raw string are value-equal"() {
        expect:
        VersionConstraint.parse("[4,latest[") == VersionConstraint.parse("[4,latest[")
    }
}
