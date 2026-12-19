package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger
import groovy.xml.XmlSlurper
import org.apache.maven.repository.internal.MavenRepositorySystemUtils
import org.eclipse.aether.AbstractRepositoryListener
import org.eclipse.aether.DefaultRepositorySystemSession
import org.eclipse.aether.RepositoryEvent
import org.eclipse.aether.RepositoryListener
import org.eclipse.aether.RepositorySystem
import org.eclipse.aether.artifact.Artifact
import org.eclipse.aether.artifact.DefaultArtifact
import org.eclipse.aether.deployment.DeployRequest
import org.eclipse.aether.installation.InstallRequest
import org.eclipse.aether.repository.LocalRepository
import org.eclipse.aether.repository.RemoteRepository
import org.eclipse.aether.supplier.RepositorySystemSupplier
import org.eclipse.aether.transfer.AbstractTransferListener
import org.eclipse.aether.transfer.TransferEvent
import org.eclipse.aether.transfer.TransferListener
import org.eclipse.aether.util.repository.AuthenticationBuilder

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/**
 * Publishes classified wrapper jars and version-level metadata to a local (and optionally remote)
 * Maven repository using the Maven Resolver (Aether) libraries directly.
 */
class PublishArtifact {

    private final Path localRepoOverride
    private final Logger logger
    private final Object localInstallLock = new Object()

    PublishArtifact(Path localRepoOverride = null, Logger logger = null) {
        this.localRepoOverride = localRepoOverride
        this.logger = logger ?: new Logger()
    }

    private static Path requireFile(Path path) {
        if (!Files.exists(path) && !Files.isDirectory(path)) {
            throw new IllegalStateException("Could not find file $path")
        }
        return path
    }

    void publishVariantJarLocal(BuiltJar builtJar) {
        publishVariantJar(builtJar, null, null, null)
    }

    void publishVersionMetadataLocal(VersionMetadata metadata) {
        publishVersionMetadata(metadata, null, null, null)
    }

    void publishVariantJar(BuiltJar builtJar, String remoteMaven, String username, String password) {
        def jarFile = requireFile(builtJar.jarPath)
        String groupId = builtJar.group
        String artifactId = builtJar.artifactId
        String version = builtJar.version
        String classifier = builtJar.classifier
        TaggedLogger log = logger.withTag("${groupId}:${artifactId}:${version}:${classifier}")
        String coordinates = "${groupId}:${artifactId}:${classifier}:${version}"

        RepositorySystem repoSystem = new RepositorySystemSupplier().get()
        try {
            def session = newSession(repoSystem, log)
            Path localRepoPath = localRepositoryPath()
            Artifact jarArtifact = new DefaultArtifact(groupId, artifactId, classifier, "jar", version)
                    .setFile(jarFile.toAbsolutePath().toFile())

            log.verbose "Installing ${coordinates} (jar) to ${localRepoPath}"
            synchronized (localInstallLock) {
                repoSystem.install(session, new InstallRequest().addArtifact(jarArtifact))
            }

            if (!remoteMaven) {
                return
            }

            log.verbose "Deploying ${coordinates} (jar) to ${remoteMaven}"
            repoSystem.deploy(session, new DeployRequest()
                    .addArtifact(jarArtifact)
                    .setRepository(remoteRepository(remoteMaven, username, password)))
        } finally {
            repoSystem.shutdown()
        }
    }

    void publishVersionMetadata(VersionMetadata metadata, String remoteMaven, String username, String password) {
        def pom = requireFile(metadata.aggregatorPomPath)
        String groupId = metadata.group
        String artifactId = metadata.artifactId
        String version = metadata.version
        TaggedLogger log = logger.withTag("${groupId}:${artifactId}:${version}")

        RepositorySystem repoSystem = new RepositorySystemSupplier().get()
        try {
            def session = newSession(repoSystem, log)
            Path localRepoPath = localRepositoryPath()

            Artifact pomArtifact = new DefaultArtifact(groupId, artifactId, null, "pom", version)
                    .setFile(pom.toAbsolutePath().toFile())
            def installRequest = new InstallRequest().addArtifact(pomArtifact)
            def deployRequest = new DeployRequest().addArtifact(pomArtifact)
            String metadataLabel = "pom"
            if (metadata.gradleModulePath.present) {
                def moduleFile = requireFile(metadata.gradleModulePath.get())
                Artifact moduleArtifact = new DefaultArtifact(groupId, artifactId, null, "module", version)
                        .setFile(moduleFile.toAbsolutePath().toFile())
                installRequest.addArtifact(moduleArtifact)
                deployRequest.addArtifact(moduleArtifact)
                metadataLabel = "pom+module"
            }

            log.verbose "Installing ${groupId}:${artifactId}:${version} (${metadataLabel}) to ${localRepoPath}"
            synchronized (localInstallLock) {
                repoSystem.install(session, installRequest)
            }

            if (!remoteMaven) {
                return
            }

            log.verbose "Deploying ${groupId}:${artifactId}:${version} (${metadataLabel}) to ${remoteMaven}"
            deployRequest.setRepository(remoteRepository(remoteMaven, username, password))
            repoSystem.deploy(session, deployRequest)
        } finally {
            repoSystem.shutdown()
        }
    }

    private DefaultRepositorySystemSession newSession(RepositorySystem repoSystem, TaggedLogger logger) {
        DefaultRepositorySystemSession session = MavenRepositorySystemUtils.newSession()
        session.setLocalRepositoryManager(repoSystem.newLocalRepositoryManager(
                session, new LocalRepository(localRepositoryPath().toString())))
        session.setRepositoryListener(repositoryListener(logger))
        session.setTransferListener(transferListener(logger))
        return session
    }

    protected static RemoteRepository remoteRepository(String url, String username, String password) {
        def builder = new RemoteRepository.Builder("maven-repo", "default", url)
        if (username || password) {
            if (!username) {
                throw new IllegalArgumentException("a password was given without a username")
            }
            def auth = new AuthenticationBuilder().addUsername(username)
            if (password) {
                auth.addPassword(password)
            }
            builder.setAuthentication(auth.build())
        }
        return builder.build()
    }

    protected Path localRepositoryPath() {
        if (localRepoOverride) {
            return localRepoOverride
        }
        def override = System.getProperty("maven.repo.local")
        if (override) {
            return Paths.get(override)
        }
        def userHome = Paths.get(System.getProperty("user.home"))
        def settings = userHome.resolve(".m2").resolve("settings.xml")
        if (Files.exists(settings)) {
            def configured = new XmlSlurper(false, false)
                    .parse(settings.toFile())
                    .localRepository
                    .text()
                    .trim()
            if (configured) {
                return Paths.get(configured.replace('${user.home}', userHome.toString()))
            }
        }
        return userHome.resolve(".m2").resolve("repository")
    }

    protected static RepositoryListener repositoryListener(TaggedLogger logger) {
        new AbstractRepositoryListener() {
            @Override
            void artifactInstalled(RepositoryEvent event) {
                logger.info "installed ${event.artifact} to ${event.file}"
            }

            @Override
            void artifactDeployed(RepositoryEvent event) {
                logger.info "deployed ${event.artifact} to ${event.repository}"
            }
        }
    }

    protected static TransferListener transferListener(TaggedLogger logger) {
        new AbstractTransferListener() {
            @Override
            void transferSucceeded(TransferEvent event) {
                String verb = event.requestType == TransferEvent.RequestType.PUT ? "uploaded" : "downloaded"
                logger.verbose "${verb} ${event.resource.resourceName}"
            }

            @Override
            void transferFailed(TransferEvent event) {
                if (event.requestType == TransferEvent.RequestType.PUT) {
                    logger.error "failed to upload ${event.resource.resourceName}: ${event.exception?.message}"
                }
            }

            @Override
            void transferCorrupted(TransferEvent event) {
                logger.error "corrupted transfer of ${event.resource.resourceName}: ${event.exception?.message}"
            }
        }
    }
}
