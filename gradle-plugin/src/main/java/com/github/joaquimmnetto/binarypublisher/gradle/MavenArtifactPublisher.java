package com.github.joaquimmnetto.binarypublisher.gradle;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar;
import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion;
import com.github.joaquimmnetto.binarypublisher.domain.Result;
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata;
import com.github.joaquimmnetto.binarypublisher.exceptions.PackageConversionException;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;
import org.apache.maven.repository.internal.MavenRepositorySystemUtils;
import org.eclipse.aether.AbstractRepositoryListener;
import org.eclipse.aether.DefaultRepositorySystemSession;
import org.eclipse.aether.RepositoryEvent;
import org.eclipse.aether.RepositoryListener;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.deployment.DeployRequest;
import org.eclipse.aether.installation.InstallRequest;
import org.eclipse.aether.repository.LocalRepository;
import org.eclipse.aether.repository.RemoteRepository;
import org.eclipse.aether.supplier.RepositorySystemSupplier;
import org.eclipse.aether.transfer.AbstractTransferListener;
import org.eclipse.aether.transfer.TransferEvent;
import org.eclipse.aether.transfer.TransferListener;
import org.eclipse.aether.util.repository.AuthenticationBuilder;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Pure-Java Maven Resolver (Aether) publisher used by {@code :gradle-plugin} so {@code :core}
 * stays free of publishing dependencies. Operational install/deploy failures are returned via
 * {@link Result}; invalid preconditions throw {@link IllegalArgumentException}.
 */
public class MavenArtifactPublisher {

    private static final String REMOTE_REPOSITORY_ID = "maven-repo";

    public Result<List<BuiltPackageVersion>, PackageConversionException> publishToMavenLocal(
            List<BuiltPackageVersion> versions,
            Optional<Path> localRepoOverride,
            Optional<String> mavenRepoLocalProp,
            Logger logger) {
        Objects.requireNonNull(versions, "versions cannot be null");
        Objects.requireNonNull(localRepoOverride, "localRepoOverride cannot be null");
        Objects.requireNonNull(mavenRepoLocalProp, "mavenRepoLocalProp cannot be null");
        var log = logger != null ? logger : new Logger();

        var userHome = Paths.get(System.getProperty("user.home")).toAbsolutePath().normalize();
        var localRepoPath = resolveLocalRepository(localRepoOverride, mavenRepoLocalProp, userHome);
        return executePublish(versions, localRepoPath, Optional.empty(), log);
    }

    public Result<List<BuiltPackageVersion>, PackageConversionException> publishToRemote(
            List<BuiltPackageVersion> versions,
            URI remoteUrl,
            String displayRepositoryName,
            Optional<String> username,
            Optional<String> password,
            Path aetherSessionDir,
            Logger logger) {
        Objects.requireNonNull(versions, "versions cannot be null");
        Objects.requireNonNull(remoteUrl, "remoteUrl cannot be null");
        Objects.requireNonNull(username, "username cannot be null");
        Objects.requireNonNull(password, "password cannot be null");
        var normalizedSessionDir = Objects.requireNonNull(aetherSessionDir, "aetherSessionDir cannot be null")
                .toAbsolutePath().normalize();
        var log = logger != null ? logger : new Logger();

        Optional<String> normalizedUser = username.filter(s -> !s.isBlank());
        Optional<String> normalizedPassword = password.filter(s -> !s.isBlank());
        if (normalizedPassword.isPresent() && normalizedUser.isEmpty()) {
            throw new IllegalArgumentException("a password was given without a username");
        }

        var remoteRepository = buildRemoteRepository(remoteUrl, normalizedUser, normalizedPassword);
        var targetLabel = displayRepositoryName != null && !displayRepositoryName.isBlank()
                ? displayRepositoryName
                : remoteUrl.toString();
        return executePublish(versions, normalizedSessionDir,
                Optional.of(new RemoteTarget(remoteRepository, targetLabel)), log);
    }

    static Path resolveLocalRepository(Optional<Path> localRepoOverride,
                                       Optional<String> mavenRepoLocalProp,
                                       Path userHome) {
        Objects.requireNonNull(localRepoOverride, "localRepoOverride cannot be null");
        Objects.requireNonNull(mavenRepoLocalProp, "mavenRepoLocalProp cannot be null");
        Path normalizedHome = Objects.requireNonNull(userHome, "userHome cannot be null")
                .toAbsolutePath().normalize();

        if (localRepoOverride.isPresent()) {
            return localRepoOverride.get().toAbsolutePath().normalize();
        }
        Optional<String> propOverride = normalizeOptional(mavenRepoLocalProp);
        if (propOverride.isPresent()) {
            return Paths.get(propOverride.get()).toAbsolutePath().normalize();
        }
        Path settingsFile = normalizedHome.resolve(".m2").resolve("settings.xml");
        if (Files.isRegularFile(settingsFile)) {
            Optional<String> configured = readLocalRepositoryFromSettings(settingsFile);
            if (configured.isPresent()) {
                String expanded = configured.get().replace("${user.home}", normalizedHome.toString());
                return Paths.get(expanded).toAbsolutePath().normalize();
            }
        }
        return normalizedHome.resolve(".m2").resolve("repository").toAbsolutePath().normalize();
    }

    private Result<List<BuiltPackageVersion>, PackageConversionException> executePublish(
            List<BuiltPackageVersion> versions,
            Path sessionRepoPath,
            Optional<RemoteTarget> remoteTarget,
            Logger log) {
        var publishedVersions = new ArrayList<BuiltPackageVersion>();
        var errors = new ArrayList<PackageConversionException>();

        var repoSystem = new RepositorySystemSupplier().get();
        try {
            for (var version : versions) {
                if (publishVersion(repoSystem, sessionRepoPath, remoteTarget, version, log, errors)) {
                    publishedVersions.add(version);
                }
            }
        } finally {
            repoSystem.shutdown();
        }
        return Result.of(publishedVersions, errors);
    }

    private static boolean publishVersion(RepositorySystem repoSystem,
                                          Path sessionRepoPath,
                                          Optional<RemoteTarget> remoteTarget,
                                          BuiltPackageVersion version,
                                          Logger log,
                                          List<PackageConversionException> errors) {
        var allJarsPublished = true;
        var metadataPublished = true;

        for (var jar : version.jars()) {
            var tag = jar.group() + ":" + jar.artifactId() + ":" + jar.version() + ":" + jar.classifier();
            var tagged = log.withTag(tag);
            try {
                publishVariantJar(repoSystem, sessionRepoPath, remoteTarget, jar, tagged);
            } catch (Exception e) {
                allJarsPublished = false;
                tagged.error("Failed to publish variant jar: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                errors.add(new PackageConversionException(tag, e));
            }
        }

        if (version.metadata().isPresent()) {
            if (allJarsPublished) {
                var metadata = version.metadata().get();
                var tag = metadata.group() + ":" + metadata.artifactId() + ":" + metadata.version();
                var tagged = log.withTag(tag);
                try {
                    publishMetadata(repoSystem, sessionRepoPath, remoteTarget, metadata, tagged);
                } catch (Exception e) {
                    metadataPublished = false;
                    tagged.error("Failed to publish version metadata: " + e.getClass().getSimpleName() + ": " + e.getMessage());
                    errors.add(new PackageConversionException(tag, e));
                }
            } else {
                metadataPublished = false;
                log.withTag(version.group() + ":" + version.artifactId() + ":" + version.version())
                        .error("Skipping version metadata publish because one or more variant jars failed to publish");
            }
        }

        return allJarsPublished && metadataPublished;
    }

    private static void publishVariantJar(RepositorySystem repoSystem,
                                          Path sessionRepoPath,
                                          Optional<RemoteTarget> remoteTarget,
                                          BuiltJar jar,
                                          TaggedLogger tagged) throws Exception {
        var tag = jar.group() + ":" + jar.artifactId() + ":" + jar.version() + ":" + jar.classifier();
        var jarFile = requireFile(jar.jarPath());
        var artifact = new DefaultArtifact(
                jar.group(), jar.artifactId(), jar.classifier(), "jar", jar.version())
                .setFile(jarFile.toFile());
        var session = newSession(repoSystem, sessionRepoPath, tagged);
        if (remoteTarget.isPresent()) {
            tagged.verbose("Deploying " + tag + " (jar) to " + remoteTarget.get().displayName());
            repoSystem.deploy(session, new DeployRequest()
                    .addArtifact(artifact)
                    .setRepository(remoteTarget.get().repository()));
        } else {
            tagged.verbose("Installing " + tag + " (jar) to " + sessionRepoPath);
            repoSystem.install(session, new InstallRequest().addArtifact(artifact));
        }
    }

    private static void publishMetadata(RepositorySystem repoSystem,
                                        Path sessionRepoPath,
                                        Optional<RemoteTarget> remoteTarget,
                                        VersionMetadata metadata,
                                        TaggedLogger tagged) throws Exception {
        var pom = requireFile(metadata.aggregatorPomPath());
        Artifact pomArtifact = new DefaultArtifact(
                metadata.group(), metadata.artifactId(), null, "pom", metadata.version())
                .setFile(pom.toFile());

        var installRequest = new InstallRequest().addArtifact(pomArtifact);
        var deployRequest = new DeployRequest().addArtifact(pomArtifact);
        var label = "pom";

        if (metadata.gradleModulePath().isPresent()) {
            var moduleFile = requireFile(metadata.gradleModulePath().get());
            Artifact moduleArtifact = new DefaultArtifact(
                    metadata.group(), metadata.artifactId(), null, "module", metadata.version())
                    .setFile(moduleFile.toFile());
            installRequest.addArtifact(moduleArtifact);
            deployRequest.addArtifact(moduleArtifact);
            label = "pom+module";
        }

        var session = newSession(repoSystem, sessionRepoPath, tagged);
        var coord = metadata.group() + ":" + metadata.artifactId() + ":" + metadata.version();
        if (remoteTarget.isPresent()) {
            tagged.verbose("Deploying " + coord + " (" + label + ") to " + remoteTarget.get().displayName());
            deployRequest.setRepository(remoteTarget.get().repository());
            repoSystem.deploy(session, deployRequest);
        } else {
            tagged.verbose("Installing " + coord + " (" + label + ") to " + sessionRepoPath);
            repoSystem.install(session, installRequest);
        }
    }

    private static RemoteRepository buildRemoteRepository(URI remoteUrl,
                                                          Optional<String> username,
                                                          Optional<String> password) {
        var builder = new RemoteRepository.Builder(
                REMOTE_REPOSITORY_ID, "default", remoteUrl.toString());
        if (username.isPresent()) {
            var auth = new AuthenticationBuilder().addUsername(username.get());
            password.ifPresent(auth::addPassword);
            builder.setAuthentication(auth.build());
        }
        return builder.build();
    }

    private static DefaultRepositorySystemSession newSession(RepositorySystem repoSystem,
                                                             Path localRepoPath,
                                                             TaggedLogger tagged) {
        DefaultRepositorySystemSession session = MavenRepositorySystemUtils.newSession();
        session.setLocalRepositoryManager(repoSystem.newLocalRepositoryManager(
                session, new LocalRepository(localRepoPath.toAbsolutePath().normalize().toString())));
        session.setRepositoryListener(repositoryListener(tagged));
        session.setTransferListener(transferListener(tagged));
        return session;
    }

    private static Path requireFile(Path path) {
        var normalized = path.toAbsolutePath().normalize();
        if (!Files.isRegularFile(normalized)) {
            throw new IllegalStateException("Could not find regular file " + normalized);
        }
        return normalized;
    }

    private static Optional<String> normalizeOptional(Optional<String> value) {
        return value.map(String::trim).filter(s -> !s.isEmpty());
    }

    private static Optional<String> readLocalRepositoryFromSettings(Path settingsFile) {
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            Document document;
            try (InputStream input = Files.newInputStream(settingsFile)) {
                document = factory.newDocumentBuilder().parse(input);
            }
            NodeList nodes = document.getElementsByTagName("localRepository");
            if (nodes.getLength() == 0) {
                return Optional.empty();
            }
            String text = nodes.item(0).getTextContent();
            return normalizeOptional(Optional.ofNullable(text));
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse Maven settings file " + settingsFile, e);
        }
    }

    private record RemoteTarget(RemoteRepository repository, String displayName) {
    }

    private static RepositoryListener repositoryListener(TaggedLogger logger) {
        return new AbstractRepositoryListener() {
            @Override
            public void artifactInstalled(RepositoryEvent event) {
                logger.info("installed " + event.getArtifact() + " to " + event.getFile());
            }

            @Override
            public void artifactDeployed(RepositoryEvent event) {
                logger.info("deployed " + event.getArtifact() + " to " + event.getRepository());
            }
        };
    }

    private static TransferListener transferListener(TaggedLogger logger) {
        return new AbstractTransferListener() {
            @Override
            public void transferSucceeded(TransferEvent event) {
                String verb = event.getRequestType() == TransferEvent.RequestType.PUT ? "uploaded" : "downloaded";
                logger.verbose(verb + " " + event.getResource().getResourceName());
            }

            @Override
            public void transferFailed(TransferEvent event) {
                if (event.getRequestType() == TransferEvent.RequestType.PUT) {
                    Throwable error = event.getException();
                    logger.error("failed to upload " + event.getResource().getResourceName()
                            + ": " + (error != null ? error.getMessage() : "unknown error"));
                }
            }

            @Override
            public void transferCorrupted(TransferEvent event) {
                Throwable error = event.getException();
                logger.error("corrupted transfer of " + event.getResource().getResourceName()
                        + ": " + (error != null ? error.getMessage() : "unknown error"));
            }
        };
    }
}
