package org.example.domain

/**
 * One entry under the config's `packages:` map — a group:artifact id, the versions to publish,
 * and the OS/arch variants each version is built for.
 */
class PackageDefinition {

    final String group
    final String artifactId
    final List<String> versions
    final List<VariantBinary> variants

    PackageDefinition(String group, String artifactId, List<String> versions, List<VariantBinary> variants) {
        this.group = group
        this.artifactId = artifactId
        this.versions = versions
        this.variants = variants
    }
}
