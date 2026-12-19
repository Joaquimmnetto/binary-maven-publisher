package com.github.joaquimmnetto.binarypublisher.domain;

import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;

import java.util.List;
import java.util.Objects;

/**
 * Output of {@code PackagesPipeline.buildAll}: every built package version plus any errors
 * encountered during version filtering, variant building, or metadata generation.
 */
public record PipelineResult(
        List<BuiltPackageVersion> versions,
        List<PackageConversionException> errors
) {

    public PipelineResult {
        Objects.requireNonNull(versions, "versions cannot be null");
        versions = List.copyOf(versions);
        Objects.requireNonNull(errors, "errors cannot be null");
        errors = List.copyOf(errors);
    }
}
