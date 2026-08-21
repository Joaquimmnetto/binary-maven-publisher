package com.github.joaquimmnetto.binarypublisher.domain

/**
 * The Maven identity of one published variant — group/artifactId/version plus an optional
 * classifier — kept separate from {@link ResolvedPackageBinary} (which only ever carries a
 * binary path and its {@link PackagingSpec}) so identity flows through the pipeline as its own
 * value rather than being duplicated onto every stage's domain object.
 */
class PackageDescription {

    /** Reserved classifier for the additive "fat" variant bundling every plain {@code <os>-<arch>}
     * binary of a package+version — see {@code PackagesPipeline}/{@code CreateWrapperProject}. */
    static final String UNIVERSAL_CLASSIFIER = "universal"

    final String group
    final String artifactId
    final String version
    final String classifier

    PackageDescription(String group, String artifactId, String version, String classifier = null) {
        this.group = group
        this.artifactId = artifactId
        this.version = version
        this.classifier = classifier
    }

    /**
     * A filesystem-unique name for this exact variant — distinct from the plain Maven artifactId.
     * Includes the version, not just artifactId/classifier: two versions of the same
     * artifactId/classifier (e.g. nodejs 24.18.1 and 26.5.1, both linux-x64) are still two
     * distinct work items processed concurrently by {@code PackagesPipeline}, and each needs its
     * own staging directory/compile output — sharing one would mean two threads scaffolding,
     * compiling, and deleting each other's stale-jar cleanup in the same directory at once.
     */
    String stagingName() {
        if (classifier) {
            return "${artifactId}-${classifier}-${version}"
        }
        return "${artifactId}-${version}"
    }

    String getFullName() {
        [group, artifactId, version, classifier].findAll().join(":")
    }

    PackageDescription withClassifier(String classifier) {
        new PackageDescription(group, artifactId, version, classifier)
    }
}
