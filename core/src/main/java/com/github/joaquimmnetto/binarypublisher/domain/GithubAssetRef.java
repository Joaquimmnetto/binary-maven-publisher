package com.github.joaquimmnetto.binarypublisher.domain;

/**
 * A single release asset on GitHub, as resolved from a variant's {@code github_release} template
 * (a {@code <tag>/<asset-name>} path, after placeholder substitution).
 */
public record GithubAssetRef(String tag, String assetName) {
}
