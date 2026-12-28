package com.github.joaquimmnetto.binarypublisher.domain

/**
 * A single release asset on GitHub, as resolved from a variant's {@code github_release} template
 * (a {@code <tag>/<asset-name>} path, after placeholder substitution) — the output of
 * {@link VariantBinary#resolveGithubAsset}.
 */
class GithubAssetRef {

    final String tag
    final String assetName

    GithubAssetRef(String tag, String assetName) {
        this.tag = tag
        this.assetName = assetName
    }
}
