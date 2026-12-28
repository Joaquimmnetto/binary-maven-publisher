# Binary Maven Publisher

A tool that wraps arbitrary binaries — native CLI tools, Node.js/Python/.NET/Ruby distributions,
or any downloadable file or archive — into synthetic Maven artifacts and publishes them to a local
(`~/.m2`) or remote Maven repository.

Once published, a non-JVM binary can be depended on like any normal Maven artifact — including
per-OS/arch variants via real Maven classifiers (`<os>-<arch>` or `<os>-<arch>-<release>`), an
optional additive `universal` jar bundling all plain OS/arch variants, an aggregator POM
(OS-activated Maven profiles), and Gradle Module Metadata (`.module`) so Gradle consumers can
resolve the right platform jar without an explicit classifier. Each published jar bundles the
binary resource alongside a small generated Java installer class that extracts it to disk.

The repository provides two front ends over a shared pure-Java core:

- **`:gradle-plugin`** (`com.github.joaquimmnetto.binary-publisher`) — pure-Java Gradle plugin
  compatible with **Gradle 8.10+ (Groovy 3)**, **Gradle 9 (Groovy 4)**, and the **Configuration
  Cache**.
- **`:cli`** — standalone YAML-driven CLI (including `--daemon-mode` watch support).
- **`:core`** — pure-Java library (Java 17 bytecode, zero Groovy runtime dependencies) containing
  domain models, version resolution/filtering, archive normalization, file selection, wrapper jar
  compilation, and metadata generation.

## Requirements

- **Runtime:** JDK 17+ (for `:cli` and consumers of `:core` / `:gradle-plugin`); Gradle 8.10+ or 9
  for `:gradle-plugin`.
- **Building from source:** JDK 21 toolchain for `:core` and `:gradle-plugin` (auto-provisioned via
  Gradle's Foojay toolchain resolver, compiled to Java 17 bytecode via `options.release = 17`) and
  JDK 17 toolchain for `:cli`.
- **Network access** when downloading binaries, querying the GitHub API, or deploying to a remote
  Maven repository.

No local Maven installation is required — publishing uses the Maven Resolver (Aether) libraries and
the JDK's own compiler/jar tools directly.

## Using the Gradle Plugin

The plugin (`com.github.joaquimmnetto.binary-publisher`) stays **decoupled from `maven-publish`
lifecycle tasks** — it does not apply `maven-publish` automatically and never hooks `publish` or
`publishToMavenLocal`. When `maven-publish` *is* applied, the plugin passively discovers
`MavenArtifactRepository` entries from `publishing.repositories` and registers a standalone
`publishBinaryPackagesTo<Repository>Repository` task for each one.

### Groovy DSL (`build.gradle`)

```groovy
plugins {
    id 'maven-publish'
    id 'com.github.joaquimmnetto.binary-publisher'
}

group = 'com.example.binaries'

publishing {
    repositories {
        maven {
            name = 'releases'
            url = uri('https://maven.example.com/releases')
            credentials {
                username = providers.environmentVariable('MAVEN_USER').orNull
                password = providers.environmentVariable('MAVEN_PASS').orNull
            }
        }
    }
}

binaryPublisher {
    // Optional: backs the convenience `publishBinaryPackages` task ('MavenLocal' or a
    // repository name from publishing.repositories).
    targetRepository = 'releases'

    // Optional: defaults to GITHUB_TOKEN, falling back to GH_TOKEN
    // githubToken = providers.gradleProperty('githubToken')

    packages {
        ccache {
            // group defaults lazily to project.group; artifactId defaults to element name
            githubRepo = 'ccache/ccache'
            versionsFromGithub = true       // resolved at task execution time, never config time
            versionConstraint = '[4.10,5.0['
            universalVariant = true         // default: true

            packaging {
                singleBinaryPattern = '.*/ccache(\\.exe)?$'
            }

            variant {
                os = 'linux'
                arch = 'x64'
                githubRelease 'v%VERSION%/ccache-%VERSION%-linux-x86_64.tar.xz'
            }
            variant {
                os = 'osx'
                arch = 'arm64'
                githubRelease 'v%VERSION%/ccache-%VERSION%-darwin.tar.gz'
            }
            variant {
                os = 'windows'
                arch = 'x64'
                githubRelease 'v%VERSION%/ccache-%VERSION%-windows-x86_64.zip'
            }
        }
    }
}
```

### Kotlin DSL (`build.gradle.kts`)

```kotlin
plugins {
    `maven-publish`
    id("com.github.joaquimmnetto.binary-publisher")
}

group = "com.example.binaries"

publishing {
    repositories {
        maven {
            name = "staging"
            url = uri(layout.buildDirectory.dir("staging-repo"))
        }
    }
}

binaryPublisher {
    targetRepository.set("staging")

    packages {
        create("mytool") {
            versions.set(listOf("1.2.0", "1.3.0"))
            packaging {
                ignoreBaseDir.set(true)
                excludePatterns.set(listOf(".*/docs/.*"))
            }
            variant {
                os.set("linux")
                arch.set("x64")
                url("https://downloads.example.com/mytool-%VERSION%-linux-x86_64.tar.gz")
            }
            variant {
                os.set("osx")
                arch.set("arm64")
                url("https://downloads.example.com/mytool-%VERSION%-darwin-arm64.zip")
                packaging {
                    singleBinaryPattern.set(".*/bin/mytool$")
                }
            }
        }
    }
}
```

### Standalone (without `maven-publish`)

You can apply `com.github.joaquimmnetto.binary-publisher` without `maven-publish` and publish
directly to Maven Local (using relative `path` templates resolved against `projectDir`):

```groovy
plugins {
    id 'com.github.joaquimmnetto.binary-publisher'
}

group = 'com.example.local'

binaryPublisher {
    packages {
        mycli {
            versions = ['1.0.0']
            universalVariant = false
            variant {
                os = 'linux'
                arch = 'x64'
                path 'dist/mycli-%VERSION%-linux'
            }
        }
    }
}
```

### Plugin Tasks

| Task | Description |
|---|---|
| `buildBinaryPackages` | Runs `:core`'s pipeline at execution time (including GitHub version discovery), builds classified jars + POM + `.module`, and writes `build/binary-publisher/manifest.json`. |
| `publishBinaryPackagesToMavenLocal` | Publishes built artifacts to Maven Local (`-Dmaven.repo.local`, `~/.m2/settings.xml`, or `~/.m2/repository`). Relative `-Dmaven.repo.local` paths resolve against `projectDir`. |
| `publishBinaryPackagesTo<Repo>Repository` | Registered for each non-`MavenLocal` Maven repository in `publishing.repositories`. Honors `allowInsecureProtocol` (plaintext `http://` fails closed unless opted in) and `PasswordCredentials`. |
| `publishBinaryPackages` | Convenience task delegating to `binaryPublisher.targetRepository` (`"MavenLocal"` or a repository name from `publishing.repositories`). |

> If both explicit `versions` and `versionsFromGithub = true` are set on a package, explicit
> `versions` takes precedence and a warning is logged (no GitHub API call is made).

## Using the CLI

### Quick start

```bash
./gradlew :cli:run --args="--yaml packages.yaml --local-maven /tmp/my-local-repo"
```

`packages.yaml` (checked into this repo) is a real, ready-to-run config covering Node.js, Python,
Ruby, .NET, and a GitHub-releases-backed tool (`ccache/ccache`). Point `--local-maven` at a scratch
directory the first time so you don't touch your real `~/.m2/repository`.

### Configuring YAML (`packages.yaml`)

A packages file has a top-level `packages:` map keyed by `group:artifactId`:

```yaml
github:
  token: # falls back to GITHUB_TOKEN, then GH_TOKEN, if left blank

packages:
  com.example.binaries:nodejs:
    versions: [22.14.0, 24.2.0]
    variant_binaries:
      - os: linux
        arch: x64
        url: https://nodejs.org/dist/v%VERSION%/node-v%VERSION%-linux-x64.tar.xz
      - os: windows
        arch: x64
        url: https://nodejs.org/dist/v%VERSION%/node-v%VERSION%-win-x64.zip
      - os: macos
        arch: arm64
        url: https://nodejs.org/dist/v%VERSION%/node-v%VERSION%-darwin-arm64.tar.gz

  com.example.binaries:mytool:
    github: owner/mytool
    versions:
      from_github: true
      constraint: '[2.0,3.0[' # optional half-open semver interval; supports 'latest' upper bound
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/mytool-x86_64-unknown-linux-musl
```

Every variant is published under the same `artifactId`, distinguished by its Maven classifier
(`<os>-<arch>` or `<os>-<arch>-<release>`). `%VERSION%`, `%OS%`, `%ARCH%`, and `%RELEASE%`
placeholders are substituted per variant/version. Each variant declares one binary source:

- **`url:`** — downloaded over HTTP(S). `.tar.gz`/`.tgz`/`.tar.xz`/`.txz`/`.7z` archives are
  automatically extracted and re-packed as `.zip`.
- **`path:`** — a local file or directory already on disk (no download).
- **`github_release:`** — `<tag-template>/<asset-name>` asset on a GitHub release (paired with
  package-level `github: owner/repo`).

See [sample_files.yaml](sample_files.yaml) for an annotated reference of all YAML options, and
[packages.yaml](packages.yaml) for a runnable example.

### CLI options

```bash
./gradlew :cli:run --args="--yaml <packages-file> [--local-maven <path>] [--cache-dir <path>] [--silent] [--timestamp] [--verbose] [--daemon-mode]"
```

| Flag | Required | Description |
|---|---|---|
| `--yaml <file>` | yes | Packages YAML config to read. |
| `--local-maven <path>` | no | Install into this local repository instead of `~/.m2/repository`. |
| `--cache-dir <path>` | no | Persistent download cache directory (default: `downloads/`). |
| `--silent` | no | Suppress all non-error output. |
| `--timestamp` | no | Prefix every log line with a UTC ISO-8601 timestamp. |
| `--verbose` | no | Log detailed pipeline stage activity. |
| `--daemon-mode` | no | Watch the YAML file for edits and incrementally publish diffs. |

To regenerate only the `.pom` and `.module` metadata for an already-published version:

```bash
./gradlew :cli:republishVersionMetadata --args="<local-repo> <groupId> <artifactId> <version> <classifier> [more classifiers...]"
```

## Consuming Published Artifacts

Once published, resolve artifacts from another build like any standard Maven dependency:

```groovy
dependencies {
    // Classifier-free (Gradle Module Metadata selects the host OS/arch automatically):
    implementation 'com.joaquimmnetto.binaries:ccache:4.13.6'

    // Or request a specific platform or the additive universal jar explicitly:
    implementation 'com.joaquimmnetto.binaries:ccache:4.13.6:linux-x86_64'
    implementation 'com.joaquimmnetto.binaries:ccache:4.13.6:universal'
}
```

## Architecture

```
config (YAML in :cli / DSL snapshot in :gradle-plugin)
  → :core PackagesPipeline.buildAll
      resolve GitHub versions → filter by versionConstraint → expand into work items
      → (parallel per variant) fetch → normalize archive → select packaged files
        → scaffold wrapper project → compile & jar
      → (per version) build additive universal jar (optional) → generate aggregator POM + .module
  → consumer publishing layer
      :cli (CliPublishRunner + PublishArtifact)
      :gradle-plugin (PublishBinaryPackagesTask + MavenArtifactPublisher)
```

- **`:core`** (`core/src/main/java/...`) — pure Java (Java 17 bytecode):
  - `domain` — immutable records (`PackagesConfig`, `PackageDefinition`, `VariantBinary`,
    `PackageDescription`, `WorkItem`, `ResolvedPackageBinary`, `WrapperMavenProject`, `BuiltJar`,
    `BuiltPackageVersion`, `VersionMetadata`, `PipelineResult`, `Result<T, E>`, `VersionConstraint`,
    `PlatformPublication`, `PackagingSpec`, `GithubAssetRef`, `VariantRemoteSource`).
  - `pipeline` — explicit stage classes orchestrated by `PackagesPipeline`, plus
    `BinaryDownloadService` and `GithubReleaseService`.
  - `logging` — dependency-free, instance-based `Logger` / `TaggedLogger` backed by a pluggable
    `LogBackend` (`ConsoleLogBackend` by default).
- **`:cli`** (`cli/src/main/groovy/...`) — Groovy CLI front end: `Main`, `PackagesConfigFactory`
  (SnakeYAML), `CliPublishRunner`, `PublishArtifact` (Aether), and `RepublishVersionMetadata`.
- **`:gradle-plugin`** (`gradle-plugin/src/main/java/...`) — pure Java (Java 17 bytecode):
  - `gradle` — `BinaryPublisherPlugin`, `GradleLogBackend`, `MavenArtifactPublisher` (Aether).
  - `gradle.dsl` — `BinaryPublisherExtension`, `BinaryPackageSpec`, `BinaryVariantSpec`,
    `BinaryPackagingSpec`, `BinaryConfigSnapshot`.
  - `gradle.tasks` — `BuildBinaryPackagesTask`, `PublishBinaryPackagesTask`, `BuildManifest`.

## Development

- Full build & verification (all modules + Java 17 bytecode checks + `validatePlugins`):
  `./gradlew build`
- Module checks:
  - `./gradlew :core:check`
  - `./gradlew :cli:test`
  - `./gradlew :gradle-plugin:check`
- Single test class:
  `./gradlew :gradle-plugin:test --tests "com.github.joaquimmnetto.binarypublisher.gradle.BinaryPublisherFunctionalSpec"`
