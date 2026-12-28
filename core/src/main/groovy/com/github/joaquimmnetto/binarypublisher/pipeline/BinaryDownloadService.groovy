package com.github.joaquimmnetto.binarypublisher.pipeline

import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Fetches variant binaries from a remote URL to a local path. Used by {@link FetchVariantBinary},
 * which treats {@code destination} as a persistent cache — so a file must never appear there
 * except as the result of a fully successful download. Downloads to a sibling {@code .part} file
 * first and only moves it into place afterwards; a failure midway (network drop, non-2xx status)
 * leaves nothing at {@code destination} for a future run to wrongly treat as already cached.
 * Follows redirects — plenty of real download sources (GitHub release assets in particular, e.g.
 * a Ruby/Python variant's {@code url:} pointing straight at one) answer with a 302 to a signed
 * URL on a different host rather than the file itself; {@code HttpClient.newHttpClient()}'s
 * default {@code Redirect.NEVER} would otherwise silently write that redirect response's (empty)
 * body to disk instead of throwing, since 3xx is below the error threshold checked below.
 */
class BinaryDownloadService {

    Path download(URI source, Path destination) {
        Files.createDirectories(destination.parent)
        Path tempFile = destination.resolveSibling("${destination.fileName}.part")
        try {
            def request = HttpRequest.newBuilder(source).GET().build()
            def response = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
                    .send(request, HttpResponse.BodyHandlers.ofFile(tempFile))
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("failed to download $source: HTTP ${response.statusCode()}")
            }
            Files.move(tempFile, destination, StandardCopyOption.REPLACE_EXISTING)
            return destination
        } finally {
            Files.deleteIfExists(tempFile)
        }
    }
}
