package com.github.joaquimmnetto.binarypublisher.gradle.dsl;

import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

import javax.inject.Inject;
import java.util.List;

/**
 * DSL configuration controlling how packaged files are selected from a resolved binary or archive.
 */
public abstract class BinaryPackagingSpec {

    @Inject
    public BinaryPackagingSpec() {
    }

    public abstract Property<String> getSingleBinaryPattern();

    public abstract Property<Boolean> getIgnoreBaseDir();

    public abstract ListProperty<String> getIncludePatterns();

    public abstract ListProperty<String> getExcludePatterns();

    boolean hasAnyValue() {
        return getSingleBinaryPattern().isPresent()
                || getIgnoreBaseDir().isPresent()
                || !getIncludePatterns().getOrElse(List.of()).isEmpty()
                || !getExcludePatterns().getOrElse(List.of()).isEmpty();
    }
}
