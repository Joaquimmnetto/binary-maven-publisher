package org.example.domain

/**
 * One (package, version, variant) combination to resolve — the output of expanding a
 * {@link PackagesConfig}, before any binary has been fetched.
 */
class WorkItem {

    final String group
    final String artifactId
    final String version
    final VariantBinary variant

    WorkItem(String group, String artifactId, String version, VariantBinary variant) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.variant = variant
    }
}
