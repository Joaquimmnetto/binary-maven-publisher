package org.example.pipeline

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

/**
 * Fetches variant binaries from a remote URL to a local path. Used by {@link FetchVariantBinary}.
 * Follows redirects — plenty of real download sources (GitHub release assets in particular, e.g.
 * a Ruby/Python variant's {@code url:} pointing straight at one) answer with a 302 to a signed
 * URL on a different host rather than the file itself; {@code HttpClient.newHttpClient()}'s
 * default {@code Redirect.NEVER} would otherwise silently write that redirect response's (empty)
 * body to disk instead of throwing, since 3xx is below the error threshold checked below.
 */
class BinaryDownloadService {

    Path download(URI source, Path destination) {
        Files.createDirectories(destination.parent)
        def request = HttpRequest.newBuilder(source).GET().build()
        def response = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
                .send(request, HttpResponse.BodyHandlers.ofFile(destination))
        if (response.statusCode() >= 400) {
            throw new IllegalStateException("failed to download $source: HTTP ${response.statusCode()}")
        }
        return response.body()
    }
}
