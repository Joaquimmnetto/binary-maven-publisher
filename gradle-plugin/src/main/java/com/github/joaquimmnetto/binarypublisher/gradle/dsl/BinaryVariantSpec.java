package com.github.joaquimmnetto.binarypublisher.gradle.dsl;

import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource;
import org.gradle.api.Action;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * DSL configuration for one OS/arch variant of a binary package.
 */
public abstract class BinaryVariantSpec {

    private final BinaryPackagingSpec packaging;
    private final List<RemoteSourceEntry> remoteSources = new ArrayList<>();
    private boolean packagingConfigured = false;

    @Inject
    public BinaryVariantSpec(ObjectFactory objects) {
        this.packaging = objects.newInstance(BinaryPackagingSpec.class);
    }

    public abstract Property<String> getOs();

    public abstract Property<String> getArch();

    public abstract Property<String> getRelease();

    public abstract Property<String> getPath();

    public void path(String pathTemplate) {
        getPath().set(pathTemplate);
    }

    public void url(String urlTemplate) {
        remoteSources.add(new RemoteSourceEntry(VariantRemoteSource.Kind.URL, urlTemplate));
    }

    public void githubRelease(String releaseTemplate) {
        remoteSources.add(new RemoteSourceEntry(VariantRemoteSource.Kind.GITHUB_RELEASE, releaseTemplate));
    }

    public BinaryPackagingSpec getPackaging() {
        return packaging;
    }

    public void packaging(Action<? super BinaryPackagingSpec> action) {
        this.packagingConfigured = true;
        action.execute(packaging);
    }

    List<RemoteSourceEntry> getRemoteSources() {
        return Collections.unmodifiableList(remoteSources);
    }

    boolean isPackagingConfigured() {
        return packagingConfigured || packaging.hasAnyValue();
    }

    static final class RemoteSourceEntry {
        final VariantRemoteSource.Kind kind;
        final String template;

        RemoteSourceEntry(VariantRemoteSource.Kind kind, String template) {
            this.kind = kind;
            this.template = template;
        }
    }
}
