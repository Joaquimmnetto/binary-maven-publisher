package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.Locale;
import java.util.Objects;

/**
 * One remote binary location for a {@link VariantBinary} — either a {@code url:} download or a
 * {@code github_release:} asset.
 */
public record VariantRemoteSource(Kind kind, String template) {

    public enum Kind {
        URL, GITHUB_RELEASE
    }

    public VariantRemoteSource {
        Objects.requireNonNull(kind, "kind cannot be null");
        if (template == null || template.isBlank()) {
            throw new IllegalArgumentException("template cannot be blank");
        }
    }

    public static VariantRemoteSource url(String template) {
        return new VariantRemoteSource(Kind.URL, template);
    }

    public static VariantRemoteSource githubRelease(String template) {
        return new VariantRemoteSource(Kind.GITHUB_RELEASE, template);
    }

    public String describe() {
        return kind.name().toLowerCase(Locale.ROOT) + " - " + template;
    }
}
