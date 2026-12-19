package com.github.joaquimmnetto.binarypublisher.domain

import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException

/**
 * Output of {@code PackagesPipeline.buildAll}: every built package version (ready for a consumer
 * to publish) plus any errors encountered during version filtering, variant building, or metadata
 * generation.
 */
class PipelineResult {

    final List<BuiltPackageVersion> versions
    final List<PackageConversionException> errors

    PipelineResult(List<BuiltPackageVersion> versions, List<PackageConversionException> errors) {
        this.versions = Objects.requireNonNull(versions, "versions cannot be null")
        this.errors = Objects.requireNonNull(errors, "errors cannot be null")
    }
}
