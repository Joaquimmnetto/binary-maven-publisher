package org.example.domain

import java.nio.file.Path
import java.nio.file.Paths

/**
 * One OS/arch build of a package, as declared under a package's `variant_binaries` list. Its
 * binary comes from either a remote {@code url} (downloaded) or a local {@code path} (used as-is).
 */
class VariantBinary {

    final String os
    final String arch
    final String release
    final String urlTemplate
    final String pathTemplate

    VariantBinary(String os, String arch, String release, String urlTemplate, String pathTemplate = null) {
        this.os = os
        this.arch = arch
        this.release = release
        this.urlTemplate = urlTemplate
        this.pathTemplate = pathTemplate
    }

    boolean isDownloadable() {
        urlTemplate != null
    }

    boolean isLocal() {
        pathTemplate != null
    }

    String classifier() {
        release ? "${os}-${arch}-${release}" : "${os}-${arch}"
    }

    /** Substitutes this variant's own placeholders (%OS%, %ARCH%, %RELEASE%) into a template. */
    String substitute(String template) {
        def resolved = template.replace("%OS%", os).replace("%ARCH%", arch)
        release ? resolved.replace("%RELEASE%", release) : resolved
    }

    URI resolveUrl(String version) {
        URI.create(substitute(urlTemplate).replace("%VERSION%", version))
    }

    Path resolvePath(String version) {
        Paths.get(substitute(pathTemplate).replace("%VERSION%", version))
    }
}
