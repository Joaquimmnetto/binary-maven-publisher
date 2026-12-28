package com.github.joaquimmnetto.binarypublisher.pipeline;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Fetches variant binaries from a remote URL to a local path using atomic {@code .part} staging.
 */
public class BinaryDownloadService {

    public Path download(URI source, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        Path tempFile = destination.resolveSibling(destination.getFileName() + ".part");
        try {
            HttpRequest request = HttpRequest.newBuilder(source).GET().build();
            HttpResponse<Path> response = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build()
                    .send(request, HttpResponse.BodyHandlers.ofFile(tempFile));
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("failed to download " + source + ": HTTP " + response.statusCode());
            }
            Files.move(tempFile, destination, StandardCopyOption.REPLACE_EXISTING);
            return destination;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while downloading " + source, e);
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }
}
