package com.github.joaquimmnetto.binarypublisher.gradle;

import com.github.joaquimmnetto.binarypublisher.gradle.dsl.BinaryConfigSnapshot;
import com.github.joaquimmnetto.binarypublisher.gradle.dsl.BinaryPublisherExtension;
import com.github.joaquimmnetto.binarypublisher.gradle.tasks.BuildBinaryPackagesTask;
import com.github.joaquimmnetto.binarypublisher.gradle.tasks.PublishBinaryPackagesTask;
import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.artifacts.ArtifactRepositoryContainer;
import org.gradle.api.artifacts.repositories.MavenArtifactRepository;
import org.gradle.api.provider.Provider;
import org.gradle.api.provider.ProviderFactory;
import org.gradle.api.publish.PublishingExtension;
import org.gradle.api.tasks.TaskProvider;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;

/**
 * Registers the {@code binaryPublisher} DSL extension and standalone build/publish tasks,
 * passively discovering Maven repositories from {@code publishing.repositories} without applying
 * {@code maven-publish} or hooking its lifecycle tasks.
 */
public class BinaryPublisherPlugin implements Plugin<Project> {

    public static final String EXTENSION_NAME = "binaryPublisher";
    public static final String BUILD_TASK_NAME = "buildBinaryPackages";
    public static final String PUBLISH_TO_MAVEN_LOCAL_TASK_NAME = "publishBinaryPackagesToMavenLocal";
    public static final String PUBLISH_CONVENIENCE_TASK_NAME = "publishBinaryPackages";
    private static final String PUBLISHING_GROUP = "publishing";
    private static final String MISSING_TARGET_REPO_MESSAGE =
            "binaryPublisher.targetRepository is not set. Configure targetRepository or run a specific "
                    + "publishBinaryPackagesTo<Repository>Repository / publishBinaryPackagesToMavenLocal task.";

    @Override
    public void apply(Project project) {
        var providers = project.getProviders();
        var projectDir = project.getProjectDir().toPath().toAbsolutePath().normalize();

        var extension = configureExtension(project, providers);
        var buildTask = registerBuildTask(project, extension, providers, projectDir);
        var publishToMavenLocalTask = registerMavenLocalTask(project, buildTask, providers, projectDir);
        registerRemoteTasks(project, buildTask);
        registerConvenienceTask(project, extension, publishToMavenLocalTask);
    }

    private BinaryPublisherExtension configureExtension(Project project, ProviderFactory providers) {
        var extension = project.getExtensions().create(EXTENSION_NAME, BinaryPublisherExtension.class);
        extension.getStagingDir().convention(project.getLayout().getBuildDirectory().dir("binary-publisher/staging"));
        extension.getDownloadDir().convention(project.getLayout().getBuildDirectory().dir("binary-publisher/downloads"));
        extension.getGithubToken().convention(resolveGithubTokenProvider(providers));

        extension.getPackages().configureEach(pkg -> {
            pkg.getGroup().convention(project.provider(() -> project.getGroup() == null ? "" : project.getGroup().toString()));
            pkg.getArtifactId().convention(pkg.getName());
            pkg.getVersionsFromGithub().convention(false);
            pkg.getUniversalVariant().convention(true);
        });
        return extension;
    }

    private TaskProvider<BuildBinaryPackagesTask> registerBuildTask(
            Project project,
            BinaryPublisherExtension extension,
            ProviderFactory providers,
            Path projectDir) {
        return project.getTasks().register(BUILD_TASK_NAME, BuildBinaryPackagesTask.class, task -> {
            task.setGroup(PUBLISHING_GROUP);
            task.setDescription("Builds classified wrapper jars and version metadata for configured binary packages.");
            task.getPackages().set(project.provider(() -> BinaryConfigSnapshot.fromExtension(extension, projectDir)));
            task.getGithubToken().set(extension.getGithubToken());
            task.getGithubApiBaseUrl().set(providers.gradleProperty("binaryPublisher.githubApiBaseUrl"));
            task.getStagingDir().set(extension.getStagingDir());
            task.getDownloadDir().set(extension.getDownloadDir());
            task.getManifestFile().set(project.getLayout().getBuildDirectory().file("binary-publisher/manifest.json"));
        });
    }

    private TaskProvider<PublishBinaryPackagesTask> registerMavenLocalTask(
            Project project,
            TaskProvider<BuildBinaryPackagesTask> buildTask,
            ProviderFactory providers,
            Path projectDir) {
        return project.getTasks().register(PUBLISH_TO_MAVEN_LOCAL_TASK_NAME, PublishBinaryPackagesTask.class, task -> {
            task.setGroup(PUBLISHING_GROUP);
            task.setDescription("Publishes built binary packages to the local Maven repository.");
            task.getTargetMode().set(PublishBinaryPackagesTask.TargetMode.MAVEN_LOCAL);
            task.getManifestFile().set(buildTask.flatMap(BuildBinaryPackagesTask::getManifestFile));
            task.getMavenRepoLocalProperty().set(resolveMavenRepoLocalProvider(providers, projectDir));
        });
    }

    private void registerRemoteTasks(Project project, TaskProvider<BuildBinaryPackagesTask> buildTask) {
        var registeredTaskNames = new LinkedHashMap<String, String>();
        project.getPluginManager().withPlugin("maven-publish", applied -> {
            var publishing = project.getExtensions().getByType(PublishingExtension.class);
            publishing.getRepositories().withType(MavenArtifactRepository.class).configureEach(repo -> {
                var repoName = repo.getName();
                if (ArtifactRepositoryContainer.DEFAULT_MAVEN_LOCAL_REPO_NAME.equals(repoName)) {
                    return;
                }
                var taskName = remotePublishTaskName(repoName);
                var existingRepo = registeredTaskNames.putIfAbsent(taskName, repoName);
                if (existingRepo != null && !existingRepo.equals(repoName)) {
                    throw new GradleException(
                            "Sanitized task name collision '" + taskName + "' between publishing repositories '"
                                    + existingRepo + "' and '" + repoName + "'");
                }
                if (existingRepo != null) {
                    return;
                }
                Provider<CredentialSnapshot> credentials = project.provider(() -> readCredentials(repo));
                project.getTasks().register(taskName, PublishBinaryPackagesTask.class, task -> {
                    task.setGroup(PUBLISHING_GROUP);
                    task.setDescription("Publishes built binary packages to Maven repository '" + repoName + "'.");
                    task.getTargetMode().set(PublishBinaryPackagesTask.TargetMode.REMOTE);
                    task.getManifestFile().set(buildTask.flatMap(BuildBinaryPackagesTask::getManifestFile));
                    task.getAetherSessionDir().set(project.getLayout().getBuildDirectory()
                            .dir("binary-publisher/aether-local/" + taskName));
                    task.getRepositoryName().set(repoName);
                    task.getRepositoryUrl().set(project.provider(repo::getUrl));
                    task.getAllowInsecureProtocol().set(project.provider(repo::isAllowInsecureProtocol));
                    task.getUsername().set(credentials.map(CredentialSnapshot::username));
                    task.getPassword().set(credentials.map(CredentialSnapshot::password));
                    task.getUnsupportedCredentialsError().set(credentials.map(CredentialSnapshot::unsupportedError));
                });
            });
        });
    }

    private void registerConvenienceTask(
            Project project,
            BinaryPublisherExtension extension,
            TaskProvider<PublishBinaryPackagesTask> publishToMavenLocalTask) {
        TaskProvider<Task> publishConvenienceTask = project.getTasks().register(
                PUBLISH_CONVENIENCE_TASK_NAME,
                task -> {
                    task.setGroup(PUBLISHING_GROUP);
                    task.setDescription("Publishes built binary packages to binaryPublisher.targetRepository.");
                });

        project.afterEvaluate(evaluated -> {
            var rawTarget = extension.getTargetRepository().getOrNull();
            if (rawTarget == null || rawTarget.isBlank()) {
                publishConvenienceTask.configure(task -> task.doLast(new FailMissingTargetRepositoryAction()));
                return;
            }
            if (ArtifactRepositoryContainer.DEFAULT_MAVEN_LOCAL_REPO_NAME.equals(rawTarget)) {
                publishConvenienceTask.configure(task -> task.dependsOn(publishToMavenLocalTask));
                return;
            }
            if (!evaluated.getPluginManager().hasPlugin("maven-publish")) {
                throw new GradleException(
                        "binaryPublisher.targetRepository is set to '" + rawTarget
                                + "', but the 'maven-publish' plugin is not applied.");
            }
            var publishing = evaluated.getExtensions().getByType(PublishingExtension.class);
            var mavenRepos = publishing.getRepositories().withType(MavenArtifactRepository.class);
            var targetRepo = mavenRepos.findByName(rawTarget);
            if (targetRepo == null) {
                var available = new ArrayList<String>();
                for (var candidate : mavenRepos) {
                    if (!ArtifactRepositoryContainer.DEFAULT_MAVEN_LOCAL_REPO_NAME.equals(candidate.getName())) {
                        available.add(candidate.getName());
                    }
                }
                throw new GradleException(
                        "binaryPublisher.targetRepository '" + rawTarget
                                + "' was not found in publishing.repositories. Available Maven repositories: "
                                + available);
            }
            var targetTaskName = remotePublishTaskName(targetRepo.getName());
            publishConvenienceTask.configure(task -> task.dependsOn(evaluated.getTasks().named(targetTaskName)));
        });
    }

    static Provider<String> resolveGithubTokenProvider(ProviderFactory providers) {
        return providers.environmentVariable("GITHUB_TOKEN")
                .filter(v -> !v.isBlank())
                .orElse(providers.environmentVariable("GH_TOKEN").filter(v -> !v.isBlank()));
    }

    static Provider<String> resolveMavenRepoLocalProvider(ProviderFactory providers, Path projectDir) {
        var baseDir = projectDir.toAbsolutePath().normalize().toString();
        return providers.systemProperty("maven.repo.local")
                .filter(v -> !v.isBlank())
                .map(raw -> {
                    var candidate = Paths.get(raw.trim());
                    var resolved = candidate.isAbsolute()
                            ? candidate.normalize()
                            : Paths.get(baseDir).resolve(candidate).normalize();
                    return resolved.toAbsolutePath().normalize().toString();
                });
    }

    static String sanitizeRepositoryName(String repoName) {
        if (repoName == null) {
            throw new GradleException("Publishing repository name cannot be null");
        }
        var parts = repoName.split("[^A-Za-z0-9]+");
        var sb = new StringBuilder();
        for (var part : parts) {
            if (!part.isEmpty()) {
                sb.append(Character.toUpperCase(part.charAt(0)));
                if (part.length() > 1) {
                    sb.append(part.substring(1));
                }
            }
        }
        if (sb.length() == 0) {
            throw new GradleException(
                    "Publishing repository name '" + repoName
                            + "' produces an empty task name segment after sanitization");
        }
        return sb.toString();
    }

    private static String remotePublishTaskName(String repoName) {
        return "publishBinaryPackagesTo" + sanitizeRepositoryName(repoName) + "Repository";
    }

    private static CredentialSnapshot readCredentials(MavenArtifactRepository repo) {
        try {
            var creds = repo.getCredentials();
            return new CredentialSnapshot(creds.getUsername(), creds.getPassword(), null);
        } catch (IllegalStateException e) {
            return new CredentialSnapshot(null, null,
                    "Repository '" + repo.getName() + "' uses unsupported credentials (only PasswordCredentials are supported): "
                            + e.getMessage());
        }
    }

    private record CredentialSnapshot(String username, String password, String unsupportedError) {
    }

    private static final class FailMissingTargetRepositoryAction implements Action<Task> {
        @Override
        public void execute(Task task) {
            throw new GradleException(MISSING_TARGET_REPO_MESSAGE);
        }
    }
}
