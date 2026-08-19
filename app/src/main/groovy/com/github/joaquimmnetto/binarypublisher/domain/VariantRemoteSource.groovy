package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

/**
 * One remote binary location for a {@link VariantBinary} — either a {@code url:} download or a
 * {@code github_release:} asset. A variant may declare several; {@link
 * com.github.joaquimmnetto.binarypublisher.pipeline.FetchVariantBinary} tries them in list order.
 */
@EqualsAndHashCode
class VariantRemoteSource {

    enum Kind {
        URL, GITHUB_RELEASE
    }

    final Kind kind
    final String template

    private VariantRemoteSource(Kind kind, String template) {
        this.kind = kind
        this.template = template
    }

    static VariantRemoteSource url(String template) {
        new VariantRemoteSource(Kind.URL, template)
    }

    static VariantRemoteSource githubRelease(String template) {
        new VariantRemoteSource(Kind.GITHUB_RELEASE, template)
    }

    String describe() {
        return "${kind.name().toLowerCase()} - ${template}"
    }

}
