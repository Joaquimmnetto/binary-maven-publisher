package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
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
 * Publishes a {@link BuiltJar} to a local (and optionally remote) Maven repository using the
 * Maven Resolver (Aether) libraries directly — no Maven installation required. The final stage of
 * the packages pipeline.
 */
class PublishArtifact {

    private final Path localRepoOverride

    /**
     * {@code PackagesPipeline} shares one {@code PublishArtifact} instance across every work
     * item, which now run concurrently — and a local Maven repository is not safe for concurrent
     * installs of the same groupId:artifactId even from independent {@code RepositorySystem}
     * instances (each {@link #publish} call creates its own): installing updates a shared,
     * artifact-level {@code maven-metadata-local.xml} (the file listing that artifactId's
     * available versions) via read-merge-write, with no locking of its own guarding that cycle.
     * Confirmed by direct reproduction: running ~30 versions of one artifactId through the real
     * pipeline in parallel corrupted that metadata file (invalid trailing XML) and silently
     * dropped roughly half the versions from it. Serializing just the install call — the only
     * step that touches the shared local repository — fixes it while leaving fetch/normalize/
     * scaffold/compile fully concurrent; a remote deploy target is a separate server expected to
     * handle concurrent uploads itself, so it isn't included in the lock.
     */
    private final Object localInstallLock = new Object()

    PublishArtifact(Path localRepoOverride = null) {
        this.localRepoOverride = localRepoOverride
    }

    private static Path requireFile(Path path) {
        if (!Files.exists(path) && !Files.isDirectory(path)) {
            throw new IllegalStateException("Could not find file $path")
        }
        return path
    }

    void publishLocal(BuiltJar builtJar) {
        publish(builtJar, null, null, null)
    }

    void publish(BuiltJar builtJar, String remoteMaven, String username, String password) {
        def pom = requireFile(builtJar.pomPath)
        def jarFile = requireFile(builtJar.jarPath)
        String groupId = builtJar.group
        String artifactId = builtJar.artifactId
        String version = builtJar.version
        String classifier = builtJar.classifier
        TaggedLogger logger = Logger.withTag(classifier ? "${groupId}:${artifactId}:${version}:${classifier}" : "${groupId}:${artifactId}:${version}")
        String coordinates = "${groupId}:${artifactId}:${classifier ?: ''}:${version}"

        // 1. Initialize Maven Resolver System. It owns connection pools and file locks,
        // so it has to be shut down again once we are done with it.
        RepositorySystem repoSystem = new RepositorySystemSupplier().get()
        try {
            Path localRepoPath = localRepositoryPath()
            logger.verbose "Using local repository at ${localRepoPath}"
            DefaultRepositorySystemSession session = MavenRepositorySystemUtils.newSession()
            session.setLocalRepositoryManager(repoSystem.newLocalRepositoryManager(
                    session, new LocalRepository(localRepoPath.toString())))
            session.setRepositoryListener(repositoryListener(logger))
            session.setTransferListener(transferListener(logger))

            // 2. Define Artifacts (JAR and existing POM). The classifier applies only to the
            // jar — the POM describes the groupId:artifactId:version as a whole, not one variant.
            // Aether artifacts are immutable: setFile() returns a new instance, so keep the result.
            Artifact jarArtifact = new DefaultArtifact(groupId, artifactId, classifier, "jar", version)
                    .setFile(jarFile.toAbsolutePath().toFile())

            Artifact pomArtifact = new DefaultArtifact(groupId, artifactId, null, "pom", version)
                    .setFile(pom.toAbsolutePath().toFile())

            // 3. Always install into the local repository — as 'mvn deploy' does, since a
            // remote-only deploy would leave nothing resolvable on this machine. Serialized
            // (see localInstallLock) since the local repo isn't safe for concurrent installs.
            logger.verbose "Installing ${coordinates} (jar+pom) to ${localRepoPath}"
            synchronized (localInstallLock) {
                repoSystem.install(session, new InstallRequest()
                        .addArtifact(jarArtifact)
                        .addArtifact(pomArtifact))
            }

            // 4. No remote configured: the local install was the whole job.
            if (!remoteMaven) {
                return
            }

            logger.verbose "Deploying ${coordinates} (jar+pom) to ${remoteMaven}"
            repoSystem.deploy(session, new DeployRequest()
                    .addArtifact(jarArtifact)
                    .addArtifact(pomArtifact)
                    .setRepository(remoteRepository(remoteMaven, username, password)))
        } finally {
            repoSystem.shutdown()
        }
    }

    protected static RemoteRepository remoteRepository(String url, String username, String password) {
        def builder = new RemoteRepository.Builder("maven-repo", "default", url)
        // Some registries authenticate with a token in either field, so a single
        // credential is valid — but silently publishing anonymously is not.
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

    /**
     * Follows Maven's own precedence, with the constructor's localRepoOverride taking priority
     * over all of it: -Dmaven.repo.local, then the <localRepository> from ~/.m2/settings.xml,
     * then the default cache location.
     */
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
                // Only uploads are worth reporting: before deploying metadata the resolver
                // tries to fetch the existing copy, and that miss is normal for a new artifact.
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
