# AGENTS.md

This file provides repository architecture, build commands, coding conventions, and engineering
invariants for AI coding agents working in this repository.

## What this is

A tool that wraps an arbitrary binary (or directory of binaries) into a synthetic Maven artifact and
publishes it to a local (`~/.m2`) or remote Maven repository — so a non-JVM binary (a native tool, a
node/python/dotnet distribution, etc.) can be depended on like a normal Maven artifact. Each version
is published as one or more classified wrapper jars (plus an optional additive `universal` jar) along
with an aggregator POM (Maven OS profiles) and Gradle Module Metadata (`.module`) so consumers can
resolve the host platform with or without an explicit classifier. The generated artifact's jar
contains no real logic beyond an installer: the bundled resource itself, plus a small generated Java
class that extracts it to disk at consumer install time.

Multi-module Gradle project (`settings.gradle`: `include('core', 'cli', 'gradle-plugin')`):

- **`:core`** — pure Java library (JDK 21 toolchain compiling to **Java 17 bytecode** via
  `options.release = 17`, verified by `verifyJava17Bytecode`). Zero Groovy in main sources or
  compile/runtime dependencies; Spock tests live in `testImplementation`. Publishing-free and
  YAML-free.
- **`:cli`** — Groovy CLI front end (JDK 17 toolchain) owning SnakeYAML parsing, CLI flags
  (including `--daemon-mode`), and Maven Resolver (Aether) publishing. Bundles `:core` directly
  into its JAR via the internal `bundleCore` configuration + `libs.bundles.core.deps` so the CLI
  distribution has no external dependency on a published `:core` artifact.
- **`:gradle-plugin`** — pure Java Gradle plugin (`com.github.joaquimmnetto.binary-publisher`, JDK
  21 toolchain compiling to **Java 17 bytecode** via `options.release = 17`, verified by
  `verifyJava17Bytecode`). Zero Groovy in main sources or runtime dependencies so a single plugin
  JAR runs cleanly on **Gradle 8.10+ (Groovy 3)** and **Gradle 9 (Groovy 4)** with full
  **Configuration Cache** compatibility. Bundles `:core` directly into the plugin JAR via
  `bundleCore` + `libs.bundles.core.deps` (with `pluginUnderTestMetadata` wired to the bundled JAR)
  so publishing to the Gradle Plugin Portal requires no separately published `:core` artifact. Tests
  use Spock + `nebula-test:12.13.1` (`IntegrationTestKitSpec`).

## Commands

- Full build & all checks (all 3 modules, Java 17 bytecode verification, `validatePlugins`):
  `./gradlew build`
- Per-module verification:
  - `./gradlew :core:check` (runs tests + `:core:verifyJava17Bytecode`)
  - `./gradlew :cli:test`
  - `./gradlew :gradle-plugin:check` (runs tests + `:gradle-plugin:verifyJava17Bytecode` +
    `:gradle-plugin:validatePlugins`)
- Run a single test class:
  `./gradlew :cli:test --tests "com.github.joaquimmnetto.binarypublisher.cli.AppTest"`
  `./gradlew :gradle-plugin:test --tests "com.github.joaquimmnetto.binarypublisher.gradle.BinaryPublisherFunctionalSpec"`
- Run the CLI:
  `./gradlew :cli:run --args="--yaml <packages-file> [--local-maven <path>] [--cache-dir <path>] [--silent] [--timestamp] [--verbose] [--daemon-mode]"`
  (`application.mainClass` in `cli/build.gradle` points at
  `com.github.joaquimmnetto.binarypublisher.cli.Main`). `--yaml` is required; all other flags are
  optional and may appear in any order.
- Rebuild version metadata only (aggregator POM + Gradle `.module`, no re-fetch/re-compile):
  `./gradlew :cli:republishVersionMetadata --args="<local-repo> <groupId> <artifactId> <version> <classifier> [more classifiers...]"`
  (runs `RepublishVersionMetadata`; classified jars must already exist under that version directory).

⚠️ Running `:cli`'s `Main` without `--local-maven` installs every built jar+pom into the **real
local Maven repository (`~/.m2/repository`)** on whatever machine runs it, and writes staging under
`testprojects/` (gitignored) plus, without `--cache-dir`, a persistent downloaded-binary cache under
`downloads/` (also gitignored). Any test driving `Main` end to end (such as `AppTest`) must always
pass `@TempDir`-scoped `--local-maven` and `--cache-dir` values so it never touches real `~/.m2` or
shares cache state across runs.

## Coding Conventions

- **`Optional<T>` internally, nullable/Gradle `Property<T>` externally:** Internal Java methods and
  accessors return/accept `Optional<T>` when empty is a valid value (for `Serializable` snapshot
  classes, store private nullable fields and expose `Optional<T>` accessors because
  `java.util.Optional` is not `Serializable`). External-facing APIs (Gradle DSL, task properties,
  public domain inputs) use nullable objects or Gradle `Property<T>`.
- **Absolute normalized `Path` objects:** External-facing inputs may be relative `String` paths, but
  must be converted to `.toAbsolutePath().normalize()` `Path` objects as soon as the base directory
  is known (e.g. `projectDir` for Gradle DSL `path` templates and relative `-Dmaven.repo.local`).
- **`Result<T, E>` for expected operational failures:** Use
  `com.github.joaquimmnetto.binarypublisher.domain.Result<T, E>` when errors are expected, valid
  operational outcomes (GitHub API errors in `ResolveGithubVersions`, publish failures in
  `CliPublishRunner` and `MavenArtifactPublisher`). Throw exceptions (`IllegalArgumentException` /
  `GradleException`) for invalid preconditions or broken configuration states (e.g. supplying a
  password without a username, missing required DSL fields).
- **Java 17 bytecode compatibility in `:core` and `:gradle-plugin`:** Both build with JDK 21 but set
  `options.release = 17` and enforce class-file major version `61` in `verifyJava17Bytecode`. Do not
  introduce Groovy into main sources or runtime dependencies of `:core` or `:gradle-plugin`.
- **Readability:** Favor short, decomposed pipeline-style helper methods and selective `var` for
  obvious local types (keeping explicit types on complex generics like
  `Result<List<BuiltPackageVersion>, PackageConversionException>`, `Optional<...>`, `Provider<...>`).

## Module Architecture

### 1. `:core` (`core/src/main/java/com/github/joaquimmnetto/binarypublisher/`)

Pure-Java library with zero publishing or YAML dependencies, split into four packages:

- **`domain`** — immutable records and plain data types (no I/O, no logging): `PackagesConfig`,
  `PackageDefinition`, `VariantBinary`, `VariantRemoteSource`, `PackagingSpec`, `VersionConstraint`,
  `PackageDescription`, `WorkItem`, `ResolvedPackageBinary`, `WrapperMavenProject`, `BuiltJar`,
  `BuiltPackageVersion`, `VersionMetadata`, `PipelineResult`, `Result<T, E>`, `GithubAssetRef`,
  `PlatformPublication`.
  - Pure derivation logic that depends only on a record's own fields lives on the record itself
    (`PackageDescription.stagingName()`, `ResolvedPackageBinary.withBinaryPath(...)`,
    `VariantBinary.classifier()`, `VariantBinary.resolveGithubAsset(...)`,
    `PackageDefinition.withVersions(...)`, `PackagesConfig.diff(...)`, `PlatformPublication.parse(...)`).
  - `PackageDescription` (`group`, `artifactId`, `version`, optional `classifier`) is computed once
    per `WorkItem` (`item.packageDescription()`) and threaded explicitly into downstream stages.
    `PackageDescription.UNIVERSAL_CLASSIFIER` (`"universal"`) is the reserved classifier for the
    additive universal jar.
- **`exceptions`** — `PackageConversionException` (carries `packageName` tag + cause/message).
- **`logging`** — minimal, dependency-free, **instance-based** logging (`Logger`, `TaggedLogger`,
  `LogBackend`, `ConsoleLogBackend`). See "Logging" below.
- **`pipeline`** — fixed sequence of named stages orchestrated by `PackagesPipeline.buildAll`, plus
  `BinaryDownloadService` and `GithubReleaseService` collaborators and `WrapperClassName.java.txt`
  (inert reference doc kept in sync with `core/src/main/resources/BinaryWrapperMain.java`):
  1. **`ResolveGithubVersions.resolve(PackagesConfig) -> Result<PackagesConfig, PackageConversionException>`**
     — fills `versions` via `GithubReleaseService.listReleaseVersions` when `versionsFromGithub` is
     `true` and `versions` is empty. If both explicit `versions` and `versionsFromGithub = true` are
     present, explicit `versions` takes precedence with a logged warning (no GitHub API call). On
     GitHub API failure, records a `PackageConversionException` in `Result.errors()` and continues
     resolving remaining packages.
  2. **`FilterPackageVersions.filter(PackagesConfig) -> FilterPackageVersions.Result`** — narrows
     versions by `VersionConstraint` half-open interval notation (e.g. `[4,latest[`) using
     `org.semver4j:semver4j` (`Semver.coerce`). Invalid semver versions or bounds drop the affected
     package and record a `PackageConversionException` in `Result.errors()`.
  3. **`ExpandPackageVariants.expand(PackagesConfig) -> List<WorkItem>`** — pure expansion of
     package → version → variant into `WorkItem`s (denormalizing `githubRepo` and `githubToken`).
     Does no filesystem/network I/O.
  4. **`FetchVariantBinary.fetch(WorkItem) -> Optional<ResolvedPackageBinary>`** — resolves local
     `path:` or downloads `url:` / `github_release:` into `downloadDir` (with atomic `.part`
     caching — see "Download caching"). Configurable `ignoreMissingSources`: `:cli` uses default
     lenient skip; `:gradle-plugin` sets `ignoreMissingSources = false` so missing sources fail fast.
  5. **`NormalizeArchive.normalizeToZip(PackageDescription, ResolvedPackageBinary) -> ResolvedPackageBinary`**
     — converts `.tar.gz`/`.tgz`/`.tar.xz`/`.txz`/`.7z` archives into `.zip` (see "Archive conversion").
  6. **`SelectPackagedFiles.select(PackageDescription, ResolvedPackageBinary) -> ResolvedPackageBinary`**
     — applies `PackagingSpec` using Java regexes (`Pattern.compile`, `matches()`):
     `singleBinaryPattern` extracts one executable; `includePatterns`/`excludePatterns`/`ignoreBaseDir`
     rebuild a filtered zip.
  7. **`CreateWrapperProject.createMavenProject(PackageDescription, ResolvedPackageBinary) -> WrapperMavenProject`**
     (and `createUniversalMavenProject(...)` for the additive `universal` jar) — scaffolds
     `src/main/resources`, `src/main/java`, and `pom.xml` under `stagingDir/<pack.stagingName()>`.
     Generated entrypoint class is `<CapitalizedArtifactId>JarInstaller` (from
     `core/src/main/resources/BinaryWrapperMain.java`) or `<CapitalizedArtifactId>UniversalJarInstaller`
     (from `core/src/main/resources/UniversalWrapperMain.java`).
  8. **`CompileAndJarProject.compile(WrapperMavenProject) -> BuiltJar`** — compiles and jars via
     `javax.tools.ToolProvider.getSystemJavaCompiler()` and `java.util.jar` with fixed entry
     timestamps for byte-reproducible builds.
  9. **`GenerateVersionMetadata.generate(...) -> Optional<VersionMetadata>`** — builds the aggregator
     POM (`GenerateAggregatorPom`, OS-activated Maven profiles plus manual-only `universal` profile)
     and Gradle Module Metadata (`GenerateGradleModuleMetadata`, omitting release-suffixed and
     `universal` classifiers from host auto-selection) under `stagingDir/version-metadata/`.

### 2. `:cli` (`cli/src/main/groovy/com/github/joaquimmnetto/binarypublisher/cli/`)

- **`Main.groovy`** — argument parsing (`--yaml`, `--local-maven`, `--cache-dir`, `--silent`,
  `--timestamp`, `--verbose`, `--daemon-mode`), `WatchService` loop with `PackagesConfig.diff(...)`
  for daemon mode, and delegation to `CliPublishRunner`.
- **`PackagesConfigFactory.groovy`** — SnakeYAML parser reading `packages:` and `github:` (with
  `GITHUB_TOKEN` → `GH_TOKEN` fallback). `publish_repositories` is not modeled yet.
- **`CliPublishRunner.groovy`** — runs `:core`'s `PackagesPipeline.buildAll`, then publishes each
  `BuiltPackageVersion` via `PublishArtifact` (variant jars first; skips version metadata if any
  variant jar fails) and returns `Result<List<BuiltPackageVersion>, PackageConversionException>`.
- **`PublishArtifact.groovy`** — Maven Resolver (Aether) local install and remote deploy. Local
  installs serialize on an instance-level `localInstallLock` to prevent `maven-metadata-local.xml`
  corruption during concurrent calls.
- **`RepublishVersionMetadata.groovy`** — standalone metadata-only refresh entry point.

### 3. `:gradle-plugin` (`gradle-plugin/src/main/java/com/github/joaquimmnetto/binarypublisher/gradle/`)

Pure-Java plugin (`id = 'com.github.joaquimmnetto.binary-publisher'`) organized into three packages:

- **`gradle` (root):**
  - `BinaryPublisherPlugin` — registers the `binaryPublisher` extension, `buildBinaryPackages`,
    `publishBinaryPackagesToMavenLocal`, passive `plugins.withPlugin("maven-publish")` repository
    discovery (`publishBinaryPackagesTo<SanitizedName>Repository`, skipping `"MavenLocal"`,
    rejecting empty sanitized names and task-name collisions), and the `publishBinaryPackages`
    convenience task (using a `private static final` `Action<Task>` when `targetRepository` is unset
    so Configuration Cache never captures the plugin instance).
  - `GradleLogBackend` — adapts `:core`'s `LogBackend` to Gradle's `Logger` (`info` → `lifecycle`,
    `verbose` → `info`, `error` → `error`).
  - `MavenArtifactPublisher` — pure-Java Aether publisher returning
    `Result<List<BuiltPackageVersion>, PackageConversionException>` (throwing
    `IllegalArgumentException` upfront if password is given without username). Uses constant
    `"maven-repo"` as Aether's `repositoryId` (keeping Gradle repo name strictly for display/errors),
    preserves leading/trailing whitespace in credentials, rejects non-regular files via
    `!Files.isRegularFile(...)`, skips metadata on variant jar failure on both local and remote
    targets, and uses a per-task `aetherSessionDir` (`build/binary-publisher/aether-local/<taskName>`)
    so remote deploys never touch `~/.m2/repository` or race across concurrent tasks.
- **`gradle.dsl`:**
  - `BinaryPublisherExtension`, `BinaryPackageSpec`, `BinaryVariantSpec`, `BinaryPackagingSpec`,
    and `BinaryConfigSnapshot`.
  - Keeping `BinaryConfigSnapshot` inside `gradle.dsl` keeps internal DSL methods (`getVariants()`,
    `getRemoteSources()`, `isPackagingConfigured()`, `hasAnyValue()`, `RemoteSourceEntry`)
    package-private instead of exposing them on the public DSL API.
  - `BinaryPackagingSpec` detects both block-style `packaging { ... }` and property-style
    `packaging.ignoreBaseDir = true` configuration via `hasAnyValue()`.
  - `BinaryConfigSnapshot` captures immutable `Serializable` snapshots lazily in a `Provider` (so
    unrelated tasks like `./gradlew tasks` succeed even on incomplete config), trims coordinate and
    identifier fields (including `versions` entries), pre-resolves relative local `path` templates
    against `projectDir`, and wraps lists with `Collections.unmodifiableList(new ArrayList<>(...))`
    — **important:** Gradle 8.14's Configuration Cache bean codec fails with `null array` when
    deserializing `List.copyOf`'s `ImmutableCollections$ListN`, so never use `List.copyOf` inside
    `BinaryConfigSnapshot` fields.
  - `resolveGithubTokenProvider` and `resolveMavenRepoLocalProvider` use Gradle 8.5+ `Provider.filter`
    (minimum supported Gradle 8 floor is **8.10+**); `resolveMavenRepoLocalProvider` captures
    `baseDir` as a `String` (not `Path`) for Configuration Cache safety and resolves relative
    `-Dmaven.repo.local` paths against `projectDir` instead of the Gradle daemon's CWD.
- **`gradle.tasks`:**
  - `BuildBinaryPackagesTask` — runs `:core`'s `PackagesPipeline.buildAll` directly (no subclassing
    of `:core`, `ignoreMissingSources = false`), fails on any `PipelineResult.errors()` or any
    declared package producing zero built versions, and emits `build/binary-publisher/manifest.json`.
  - `PublishBinaryPackagesTask` — consumes `manifest.json` (`@InputFile`), enforces fail-closed
    `allowInsecureProtocol` on plaintext `http://` repos and `unsupportedCredentialsError` for
    non-`PasswordCredentials` repos, and delegates to `MavenArtifactPublisher`.
  - `BuildManifest` — Gson serializer/deserializer using private flat `String` wire DTOs so Gson
    never reflects into `java.nio.file.Path` or `java.util.Optional` under JDK 17/21 encapsulation.

## Key Implementation Details & Gotchas

### Parallel processing & `stagingName()`
`PackagesPipeline.buildAll` processes `WorkItem`s in parallel (`workItems.parallelStream()`). Each
item's `PackageDescription.stagingName()` (`<artifactId>-<classifier>-<version>`) isolates its
staging and compile directories so multiple versions/classifiers of the same package build
concurrently without clobbering each other. Version-level universal variant creation and metadata
generation run sequentially after the parallel wave per `group:artifactId:version`. One item's
failure is caught and recorded in `PipelineResult.errors()` without aborting remaining items.

⚠️ Known edge case: two `variant_binaries` entries resolving to the same classifier for the same
package/version collide on `stagingName()` during parallel builds.

### Universal variant
When `universalVariant` is `true` (the default), `PackagesPipeline.buildUniversalVariant` bundles
all plain `<os>-<arch>` variants (excluding release-suffixed classifiers like `-musl`) into an
additive `universal` jar resolvable via explicit classifier only. Its entrypoint template
(`core/src/main/resources/UniversalWrapperMain.java`) duplicates `VariantBinary`'s OS/arch
normalization (`detectedOs`/`detectedArch`) because it runs standalone at consumer install time —
if `VariantBinary` gains new OS/arch aliases, update `UniversalWrapperMain.java` too (and keep
`WrapperClassName.java.txt` in sync with `BinaryWrapperMain.java`).

### Download caching
`FetchVariantBinary` treats `downloadDir` as a persistent cache keyed by
`artifactId/version/classifier/filename`. Both `BinaryDownloadService` and `GithubReleaseService`
write to a sibling `<name>.part` file and atomically `Files.move` on completion (deleting `.part`
in `finally`), so interrupted downloads never leave corrupt cache hits. `path:` variants are never
cached.

### GitHub release integration (`GithubReleaseService`)
Talks to `https://api.github.com` (base URL injectable via constructor for loopback tests; in
`:gradle-plugin` via internal `-PbinaryPublisher.githubApiBaseUrl=...`):
- `listReleaseVersions(repo, token)` — `GET /repos/{repo}/releases?per_page=100` (first page only,
  no pagination), excludes drafts/prereleases, strips leading `v` from `tag_name`.
- `downloadAsset(repo, GithubAssetRef, destination, token)` — resolves asset id via release tag,
  then downloads with `Accept: application/octet-stream`. Uses `java.net.http.HttpClient` default
  redirect handling, which automatically strips `Authorization` on cross-host redirects to signed
  object-storage URLs (do not replace with a client that forwards auth headers across redirects).
- JSON parsing uses Gson (`com.google.code.gson:gson:2.13.1`), keeping `:core` Groovy-free.

### Archive conversion (`NormalizeArchive`)
Converts `.tar.gz`/`.tgz`/`.tar.xz`/`.txz`/`.7z` to `.zip` because `BinaryWrapperMain.java` uses
zip magic-number detection (`isZipFile`) to decide whether to extract a directory or install a raw
executable.
- `.xz` and `.7z` are detected strictly by magic bytes (`XZCompressorInputStream.matches`,
  `SevenZFile.matches`), independent of filename.
- `.tar.gz`/`.tgz` requires **both** the filename extension *and* a real gzip magic signature
  (`GzipCompressorInputStream.matches`), so fake `.tar.gz` plain-text test fixtures fall through
  safely while genuine `.7z`/`.tar.xz` fixtures must contain real archive bytes.
- Dependencies: `org.apache.commons:commons-compress` and `org.tukaani:xz` (`SevenZFile` does not
  implement `InputStream`; read via `read(byte[])` after `getNextEntry()`).

### Logging
`com.github.joaquimmnetto.binarypublisher.logging.Logger` is an **instance-based** logger wrapping
a pluggable `LogBackend` (`info`, `verbose`, `error`) — no static global state, no SLF4J/Log4j:
- `Logger.console(silent, timestamps, verbose)` creates a `ConsoleLogBackend`-backed instance for
  `:cli` and standalone callers (`silent` suppresses `info`/`verbose` while always printing `error`
  to stderr; `timestamps` prefixes each line with UTC `Instant.now()`).
- `Logger.of(LogBackend)` wraps any custom backend — `:gradle-plugin` passes `new GradleLogBackend(getLogger())`.
- `logger.withTag(String)` / `logger.withTag(PackageDescription)` returns a lightweight
  `TaggedLogger` prefixing `[tag] ` onto every message.

## Tests

- **`:core` tests (`core/src/test/groovy/...`):** Hermetic Spock specs (211 tests) using loopback
  `HttpServer` fixtures and `@TempDir`.
- **`:cli` unit & consumer tests (`cli/src/test/groovy/...`):** 55 tests including:
  - `cli/` unit/e2e specs (`AppTest`, `CliPublishRunnerTest`, `DaemonModeTest`,
    `PackagesConfigFactoryTest`, `PublishArtifactTest`, `RepublishVersionMetadataTest`).
  - `consumer/` real integration tests (`MavenConsumerTest`, `GradleConsumerTest`,
    `PublishedModuleFileShapeSpec`) that resolve published artifacts with real Apache Maven 3.9.9
    (cached under `build/test-tools/` via `MavenDistribution`) + `os-maven-plugin` and real Gradle
    TestKit + `com.google.osdetector`. **First run requires network access.** Note `libs.versions.toml`
    pins `groovy-all = "4.0.32"` to match Gradle 9.6.1's bundled Groovy in `gradleTestKit()`; keep
    this aligned if the Gradle wrapper version changes. In `ProcessBuilder`, convert Groovy GStrings
    with `.collect { it.toString() }` to avoid `ArrayStoreException`.
- **`:gradle-plugin` tests (`gradle-plugin/src/test/groovy/...`):** 50 Spock + `nebula-test:12.13.1`
  (`IntegrationTestKitSpec`) tests — zero raw `GradleRunner.create()`:
  - `GradleLogBackendSpec`, `MavenArtifactPublisherSpec`, `BinaryPublisherFunctionalSpec`,
    `BinaryPublisherConsumerSpec`.
  - Requires `junit:4.13.2` and `spock-junit4` in `testImplementation` so `nebula-test`'s JUnit 4
    `@Rule TestName` executes on JUnit Platform.
  - `BinaryPublisherFunctionalSpec` includes an `@Unroll` matrix running authenticated HTTP deploy +
    `--configuration-cache` (asserting `Reusing configuration cache.` on the second run) on **both
    Gradle 9.6.1 and Gradle 8.14**.

### Other root files
- `sample_files.yaml` — illustrative YAML config reference (not meant to be run directly).
- `packages.yaml` — runnable real-world config verified against live URLs and `ccache/ccache`,
  runnable via `./gradlew :cli:run --args="--yaml packages.yaml --local-maven <path>"`.
