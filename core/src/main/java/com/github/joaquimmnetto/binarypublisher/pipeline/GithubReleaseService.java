package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.GithubAssetRef;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Talks to the GitHub REST API for {@code github_release}-backed packages and variants using Gson.
 */
public class GithubReleaseService {

    private static final String RELEASE_MEDIA_TYPE = "application/vnd.github+json";
    private static final int RELEASES_PER_PAGE = 100;

    private final String apiBase;

    public GithubReleaseService() {
        this("https://api.github.com");
    }

    public GithubReleaseService(String apiBase) {
        this.apiBase = apiBase;
    }

    public List<String> listReleaseVersions(String repo, String token) throws IOException {
        HttpResponse<String> response = send(
                apiRequest(apiBase + "/repos/" + repo + "/releases?per_page=" + RELEASES_PER_PAGE, token, RELEASE_MEDIA_TYPE),
                HttpResponse.BodyHandlers.ofString(),
                "listing releases for " + repo);
        requireSuccess(response, "list releases for " + repo);

        JsonElement parsed = JsonParser.parseString(response.body());
        if (!parsed.isJsonArray()) {
            throw new IllegalStateException("unexpected GitHub releases response for " + repo);
        }
        List<String> versions = new ArrayList<>();
        for (JsonElement element : parsed.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject release = element.getAsJsonObject();
            if (isTrue(release, "draft") || isTrue(release, "prerelease")) {
                continue;
            }
            String tagName = optionalString(release, "tag_name");
            if (tagName != null) {
                versions.add(versionFromTag(tagName));
            }
        }
        return versions;
    }

    public Path downloadAsset(String repo, GithubAssetRef asset, Path destination, String token) throws IOException {
        long assetId = findAssetId(repo, asset, token);
        Files.createDirectories(destination.getParent());
        Path tempFile = destination.resolveSibling(destination.getFileName() + ".part");
        try {
            HttpResponse<Path> response = send(
                    apiRequest(apiBase + "/repos/" + repo + "/releases/assets/" + assetId, token, "application/octet-stream"),
                    HttpResponse.BodyHandlers.ofFile(tempFile),
                    "downloading asset " + asset.assetName() + " (" + repo + "@" + asset.tag() + ")");
            requireSuccess(response, "download asset " + asset.assetName() + " (" + repo + "@" + asset.tag() + ")");
            Files.move(tempFile, destination, StandardCopyOption.REPLACE_EXISTING);
            return destination;
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    private long findAssetId(String repo, GithubAssetRef asset, String token) throws IOException {
        HttpResponse<String> response = send(
                apiRequest(apiBase + "/repos/" + repo + "/releases/tags/" + asset.tag(), token, RELEASE_MEDIA_TYPE),
                HttpResponse.BodyHandlers.ofString(),
                "finding release " + repo + "@" + asset.tag());
        requireSuccess(response, "find release " + repo + "@" + asset.tag());

        JsonElement parsed = JsonParser.parseString(response.body());
        if (!parsed.isJsonObject()) {
            throw new IllegalStateException("unexpected GitHub release response for " + repo + "@" + asset.tag());
        }
        JsonElement assetsElement = parsed.getAsJsonObject().get("assets");
        if (assetsElement != null && assetsElement.isJsonArray()) {
            JsonArray assets = assetsElement.getAsJsonArray();
            for (JsonElement element : assets) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject candidate = element.getAsJsonObject();
                String name = optionalString(candidate, "name");
                if (asset.assetName().equals(name)) {
                    JsonElement idElement = candidate.get("id");
                    if (idElement != null && idElement.isJsonPrimitive()) {
                        return idElement.getAsLong();
                    }
                }
            }
        }
        throw new IllegalStateException("release " + repo + "@" + asset.tag() + " has no asset named " + asset.assetName());
    }

    private static boolean isTrue(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isBoolean() && el.getAsBoolean();
    }

    private static String optionalString(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private static String versionFromTag(String tag) {
        return tag.startsWith("v") ? tag.substring(1) : tag;
    }

    private static HttpRequest apiRequest(String url, String token, String accept) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).header("Accept", accept);
        if (token != null && !token.isEmpty()) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder.GET().build();
    }

    private static <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler, String action)
            throws IOException {
        try {
            return HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build()
                    .send(request, handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while " + action, e);
        }
    }

    private static void requireSuccess(HttpResponse<?> response, String action) {
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("failed to " + action + ": HTTP " + response.statusCode());
        }
    }
}
