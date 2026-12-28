package com.github.joaquimmnetto.binarypublisher.gradle.dsl;

import org.gradle.api.Action;
import org.gradle.api.NamedDomainObjectContainer;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.model.ObjectFactory;
import org.gradle.api.provider.Property;

import javax.inject.Inject;

/**
 * Top-level {@code binaryPublisher} Gradle extension.
 */
public abstract class BinaryPublisherExtension {

    private final NamedDomainObjectContainer<BinaryPackageSpec> packages;

    @Inject
    public BinaryPublisherExtension(ObjectFactory objects) {
        this.packages = objects.domainObjectContainer(
                BinaryPackageSpec.class,
                name -> objects.newInstance(BinaryPackageSpec.class, name));
    }

    public abstract Property<String> getTargetRepository();

    public abstract Property<String> getGithubToken();

    public abstract DirectoryProperty getStagingDir();

    public abstract DirectoryProperty getDownloadDir();

    public NamedDomainObjectContainer<BinaryPackageSpec> getPackages() {
        return packages;
    }

    public void packages(Action<? super NamedDomainObjectContainer<BinaryPackageSpec>> action) {
        action.execute(packages);
    }
}
