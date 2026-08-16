package com.github.joaquimmnetto.binarypublisher.pipeline

import groovy.json.JsonSlurper
import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Talks to the GitHub REST API for `github_release`-backed packages/variants: listing a repo's
 * release versions (for `versions: { from_github: true }`) and downloading a named release asset
 * by tag (for a variant's `github_release`). Authenticates with a bearer token when one is
 * supplied — the only auth GitHub's REST API actually needs; `username`/`GITHUB_USER` from the
 * sample config has no effect on a request and is never read.
 *
 * {@code apiBase} defaults to the real GitHub API but is overridable so tests can point it at a
 * local fixture instead of the network. JSON responses are parsed with {@code groovy.json.JsonSlurper}
 * — already pulled in by the `groovy-all` umbrella dependency, so no new library is needed.
 */
class GithubReleaseService {

    private static final String RELEASE_MEDIA_TYPE = "application/vnd.github+json"
    private static final int RELEASES_PER_PAGE = 100

    private final String apiBase

    GithubReleaseService(String apiBase = "https://api.github.com") {
        this.apiBase = apiBase
    }

    /**
     * Lists the repo's release versions, oldest API-listing-order preserved, with draft and
     * pre-release entries excluded — only real, published releases are usable versions. A tag's
     * leading {@code v} (e.g. {@code v2.0.11}) is stripped to produce the version string, so that
     * substituting it back into a {@code v%VERSION%} github_release template reconstructs the tag.
     */
    List<String> listReleaseVersions(String repo, String token) {
        def response = send(apiRequest("${apiBase}/repos/${repo}/releases?per_page=${RELEASES_PER_PAGE}",
                token, RELEASE_MEDIA_TYPE), HttpResponse.BodyHandlers.ofString())
        requireSuccess(response, "list releases for ${repo}")
        List releases = new JsonSlurper().parseText(response.body()) as List
        releases.findAll { !it.draft && !it.prerelease }.collect { versionFromTag(it.tag_name as String) }
    }

    /**
     * Downloads {@code asset} to {@code destination}, which {@link FetchVariantBinary} treats as
     * a persistent cache — so, as with {@link BinaryDownloadService}, a file must never appear
     * there except as the result of a fully successful download; this downloads to a sibling
     * {@code .part} file and only moves it into place afterwards. Resolves the asset's numeric id
     * from the tagged-release endpoint first, then requests the asset itself with
     * {@code Accept: application/octet-stream}; GitHub answers that with a redirect to a signed,
     * short-lived URL on a different host. {@code HttpClient}'s default redirect handling already
     * strips the {@code Authorization} header on a cross-host redirect, which is exactly what's
     * wanted here — the signed URL is self-authorizing, and forwarding a bearer token to it would
     * do nothing but leak it.
     */
    Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) {
        long assetId = findAssetId(repo, asset, token)
        Files.createDirectories(destination.parent)
        Path tempFile = destination.resolveSibling("${destination.fileName}.part")
        try {
            def response = send(apiRequest("${apiBase}/repos/${repo}/releases/assets/${assetId}",
                    token, "application/octet-stream"), HttpResponse.BodyHandlers.ofFile(tempFile))
            requireSuccess(response, "download asset ${asset.assetName} (${repo}@${asset.tag})")
            Files.move(tempFile, destination, StandardCopyOption.REPLACE_EXISTING)
            return destination
        } finally {
            Files.deleteIfExists(tempFile)
        }
    }

    private long findAssetId(String repo, GithubAssetRef asset, String token) {
        def response = send(apiRequest("${apiBase}/repos/${repo}/releases/tags/${asset.tag}",
                token, RELEASE_MEDIA_TYPE), HttpResponse.BodyHandlers.ofString())
        requireSuccess(response, "find release ${repo}@${asset.tag}")
        Map release = new JsonSlurper().parseText(response.body()) as Map
        def match = (release.assets as List).find { it.name == asset.assetName }
        if (!match) {
            throw new IllegalStateException("release ${repo}@${asset.tag} has no asset named ${asset.assetName}")
        }
        match.id as long
    }

    private static String versionFromTag(String tag) {
        tag.startsWith("v") ? tag.substring(1) : tag
    }

    private static HttpRequest apiRequest(String url, String token, String accept) {
        def builder = HttpRequest.newBuilder(URI.create(url)).header("Accept", accept)
        if (token) {
            builder.header("Authorization", "Bearer ${token}")
        }
        builder.GET().build()
    }

    private static <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
        HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build().send(request, handler)
    }

    private static void requireSuccess(HttpResponse<?> response, String action) {
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("failed to ${action}: HTTP ${response.statusCode()}")
        }
    }
}
