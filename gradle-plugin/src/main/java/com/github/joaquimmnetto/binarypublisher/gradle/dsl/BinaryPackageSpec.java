package com.github.joaquimmnetto.binarypublisher.gradle.dsl;

import org.gradle.api.Action;
import org.gradle.api.Named;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * DSL configuration for one published binary package coordinate.
 */
public abstract class BinaryPackageSpec implements Named {

    private final String name;
    private final ObjectFactory objects;
    private final BinaryPackagingSpec packaging;
    private final List<BinaryVariantSpec> variants = new ArrayList<>();
    private boolean packagingConfigured = false;

    @Inject
    public BinaryPackageSpec(String name, ObjectFactory objects) {
        this.name = name;
        this.objects = objects;
        this.packaging = objects.newInstance(BinaryPackagingSpec.class);
    }

    @Override
    public String getName() {
        return name;
    }

    public abstract Property<String> getGroup();

    public abstract Property<String> getArtifactId();

    public abstract ListProperty<String> getVersions();

    public abstract Property<String> getGithubRepo();

    public abstract Property<Boolean> getVersionsFromGithub();

    public abstract Property<String> getVersionConstraint();

    public abstract Property<Boolean> getUniversalVariant();

    public BinaryPackagingSpec getPackaging() {
        return packaging;
    }

    public void packaging(Action<? super BinaryPackagingSpec> action) {
        this.packagingConfigured = true;
        action.execute(packaging);
    }

    public void variant(Action<? super BinaryVariantSpec> action) {
        var variant = objects.newInstance(BinaryVariantSpec.class);
        action.execute(variant);
        variants.add(variant);
    }

    List<BinaryVariantSpec> getVariants() {
        return Collections.unmodifiableList(variants);
    }

    boolean isPackagingConfigured() {
        return packagingConfigured || packaging.hasAnyValue();
    }
}
