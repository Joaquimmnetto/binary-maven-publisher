package org.example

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

class Maven {

    private final Path pomXml
    private final Path jar
    private final Path localRepoOverride

    Maven(Path pomXml, Path jar, Path localRepoOverride = null) {
        this.pomXml = pomXml
        this.jar = jar
        this.localRepoOverride = localRepoOverride
    }

    Path requireFile(Path path) {
        if(!Files.exists(path) && !Files.isDirectory(path)) {
            throw new IllegalStateException("Could not find file $path")
        }
        return path
    }

    void publishLocal(String groupId, String artifactId, String version) {
        publish(groupId, artifactId, version, null, null, null)
    }

    void publish(String groupId, String artifactId, String version, String remoteMaven, String username, String password) {
        def pom = requireFile(pomXml)
        def jar = requireFile(jar)

        // 1. Initialize Maven Resolver System. It owns connection pools and file locks,
        // so it has to be shut down again once we are done with it.
        RepositorySystem repoSystem = new RepositorySystemSupplier().get()
        try {
            DefaultRepositorySystemSession session = MavenRepositorySystemUtils.newSession()
            session.setLocalRepositoryManager(repoSystem.newLocalRepositoryManager(
                    session, new LocalRepository(localRepositoryPath().toString())))
            session.setRepositoryListener(repositoryListener())
            session.setTransferListener(transferListener())

            // 2. Define Artifacts (JAR and your existing POM)
            // Aether artifacts are immutable: setFile() returns a new instance, so keep the result.
            Artifact jarArtifact = new DefaultArtifact(groupId, artifactId, null, "jar", version)
                    .setFile(jar.toAbsolutePath().toFile())

            Artifact pomArtifact = new DefaultArtifact(groupId, artifactId, null, "pom", version)
                    .setFile(pom.toAbsolutePath().toFile())

            // 3. Always install into the local repository — as 'mvn deploy' does, since a
            // remote-only deploy would leave nothing resolvable on this machine.
            repoSystem.install(session, new InstallRequest()
                    .addArtifact(jarArtifact)
                    .addArtifact(pomArtifact))

            // 4. No remote configured: the local install was the whole job.
            if (!remoteMaven) {
                return
            }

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

    protected static RepositoryListener repositoryListener() {
        new AbstractRepositoryListener() {
            @Override
            void artifactInstalled(RepositoryEvent event) {
                println "installed ${event.artifact} to ${event.file}"
            }

            @Override
            void artifactDeployed(RepositoryEvent event) {
                println "deployed ${event.artifact} to ${event.repository}"
            }
        }
    }

    protected static TransferListener transferListener() {
        new AbstractTransferListener() {
            @Override
            void transferFailed(TransferEvent event) {
                // Only uploads are worth reporting: before deploying metadata the resolver
                // tries to fetch the existing copy, and that miss is normal for a new artifact.
                if (event.requestType == TransferEvent.RequestType.PUT) {
                    System.err.println "failed to upload ${event.resource.resourceName}: ${event.exception?.message}"
                }
            }

            @Override
            void transferCorrupted(TransferEvent event) {
                System.err.println "corrupted transfer of ${event.resource.resourceName}: ${event.exception?.message}"
            }
        }
    }
}
