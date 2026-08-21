# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A tool that wraps an arbitrary binary (or directory of binaries) into a synthetic Maven artifact and
publishes it to a local (`~/.m2`) or remote Maven repository — so a non-JVM binary (a native tool, a
node/python/dotnet distribution, etc.) can be depended on like a normal Maven artifact. Each version
is published as one or more classified wrapper jars plus an aggregator POM (Maven OS profiles) and
Gradle Module Metadata (`.module`) so consumers can resolve the host platform with or without an
explicit classifier. The generated artifact's jar contains no real logic beyond an installer: the
bundled resource itself, plus a small generated Java class that extracts it to disk at consumer install
time.

Single-module Gradle project (`app`), source written in Groovy targeting the Java 17 toolchain.

## Commands

- Build: `./gradlew build`
- Compile only: `./gradlew compileGroovy`
- Run all tests: `./gradlew test`
- Run a single test class: `./gradlew test --tests "com.github.joaquimmnetto.binarypublisher.cli.AppTest"`
- Run the CLI: `./gradlew run --args="--yaml <packages-file> [--local-maven <local-maven-repo-path>] [--cache-dir <path>] [--silent] [--timestamp] [--verbose]"`
  (`application.mainClass` in `build.gradle` points at `com.github.joaquimmnetto.binarypublisher.cli.Main`
  (`app/src/main/groovy/com/github/joaquimmnetto/binarypublisher/cli/Main.groovy`), the real entry point). `--yaml` is required;
  `--local-maven`, `--cache-dir`, `--silent`, `--timestamp`, and `--verbose` are optional and all
  flags can appear in any order.
- Rebuild version metadata only (aggregator POM + Gradle `.module`, no re-fetch/re-compile):
  `./gradlew republishVersionMetadata --args="<local-repo> <groupId> <artifactId> <version> <classifier> [more classifiers...]"`
  (runs `RepublishVersionMetadata`; classified jars must already exist under that version directory).

⚠️ Running `Main` without `--local-maven` installs every built jar+pom into the **real local Maven
repository (`~/.m2/repository`)** on whatever machine runs it, and generates a project directory
under `testprojects/` (gitignored) plus, without `--cache-dir`, a downloaded-binary cache under
`downloads/` (also gitignored) — see "Download caching" below; that default location is a real,
persistent directory in the current working directory, not a temp dir, so `AppTest` (and any other
test that drives `Main` end to end) must always pass an explicit `--cache-dir` pointed at a
`@TempDir`, exactly as it already does for `--local-maven`, or it will silently read/write that
shared directory across test runs. Pass `--local-maven <path>` to install into a sandboxed local
repo instead — it flows through to `PublishArtifact`'s constructor (`localRepoOverride`), which
takes priority over `-Dmaven.repo.local`, `~/.m2/settings.xml`, the `~/.m2/repository` default, and
(if the config ever grows one) any local-repo setting in the YAML itself — nothing else in the
resolution chain is allowed to override an explicit `--local-maven`. `AppTest` uses Spock's
`@TempDir` for both this and `--cache-dir` so it never touches the real `~/.m2` or the real
`downloads/`; it also spins up a loopback-only `com.sun.net.httpserver.HttpServer` fixture so it
never hits the real network either.

## Architecture

Source is split into four packages under `com.github.joaquimmnetto.binarypublisher`, mirrored by the test tree:

- **`cli`** — argument parsing and delegation (`Main.groovy`). `RepublishVersionMetadata` lives here
  too: a small standalone entry point for metadata-only refreshes.
- **`domain`** — plain data objects (no I/O, no logging): `PackagesConfig`, `PackageDefinition`,
  `VariantBinary`, `PackageDescription`, `ResolvedPackageBinary`, `WorkItem`, `WrapperMavenProject`,
  `BuiltJar`, `GithubAssetRef`, `PublishedClassifierJar`, `VersionMetadata`, `PlatformPublication`.
  Each one is the output shape of exactly one pipeline stage (see below) and the input shape of the
  next — a small amount of *pure* derivation logic that only needs a domain object's own fields
  lives on the object itself rather than in the stage that would otherwise recompute it (e.g.
  `PackageDescription.stagingName()`, `ResolvedPackageBinary.withBinaryPath(...)`,
  `VariantBinary.classifier()`, `VariantBinary.resolveGithubAsset(...)`,
  `PackageDefinition.withVersions(...)`, `PlatformPublication.parse(...)`), but nothing here touches
  the filesystem or network.

  `PackageDescription` (group, artifactId, version, an optional classifier) is the Maven identity of
  one variant, kept as its own value rather than duplicated onto every stage's domain object.
  `PackageDescription.UNIVERSAL_CLASSIFIER` (`"universal"`) is a reserved classifier constant for
  the additive "universal variant" — see "Universal variant" below. It's
  computed once, from a `WorkItem`, via `WorkItem.getPackageDescription()` (`item.packageDescription`
  — `new PackageDescription(group, artifactId, version, variant.classifier())`), and threaded
  explicitly through every later stage call (`normalizeToZip(pack, resolved)`,
  `select(pack, resolved)`, `crateMavenProject(pack, resolved)`) rather than recomputed. Because of
  this, `ResolvedPackageBinary` itself carries only a `binaryPath` and its `PackagingSpec` — no
  group/artifactId/version/classifier of its own, and no `stagingName()`/`fullName()` — so a stage
  that only needs the binary's identity (`SelectPackagedFiles`, `NormalizeArchive`,
  `CreateWrapperProject`) takes the `PackageDescription` as an explicit first parameter instead of
  reading it off the resolved binary.
- **`logging`** — `Logger` (see below), the one piece of cross-cutting infrastructure everything else
  is allowed to call directly rather than receive via constructor injection.
- **`pipeline`** — everything that does actual work, structured as a fixed sequence of named stages
  rather than a generic `Command`/`Stage<I,O>` interface (deliberately rejected — see below) or a
  scattered set of independently-callable services: `ReadPackagesConfig`, `ResolveGithubVersions`,
  `ExpandPackageVariants`, `FetchVariantBinary`, `NormalizeArchive`, `CreateWrapperProject`,
  `CompileAndJarProject`, `PublishArtifact`, `FinalizeVersionPublication` (with
  `GenerateAggregatorPom` and `GenerateGradleModuleMetadata`), orchestrated by `PackagesPipeline`;
  plus `BinaryDownloadService`/`GithubReleaseService` (plain collaborators `FetchVariantBinary` and
  `ResolveGithubVersions` call, not stages in their own right) and `WrapperClassName.java.txt` (an
  inert reference file, see below). Each stage class has one method named for what it does (`read`,
  `resolve`, `expand`, `fetch`, `normalize`, `select`, `crateMavenProject`, `compile`,
  `publishVariantJarLocal`/`publishVersionMetadataLocal`, `finalizeVersion`) taking the previous
  stage's output domain object and returning the next one — never a generic `execute()`.
  Constructor parameters are for collaborators/config that stay fixed across calls (e.g.
  `PublishArtifact(localRepoOverride)`, `FetchVariantBinary(downloadDir, downloadService)`); anything
  that varies per call, like the domain object being transformed, is a method parameter instead.
  One Groovy gotcha to know about: a constructor parameter's default value expression must not
  reference another parameter that is *itself* defaulted (Groovy generates one overload per dropped
  trailing default, and the shorter overloads don't have that other parameter in scope) — build such
  values in the constructor body instead, as `PackagesPipeline` does for its `fetchStage`/
  `scaffoldStage`/`publishStage` collaborators, each of whose real default depends on another
  (itself-defaulted) constructor parameter.

  This project went through an explicit domain/service architecture before landing here, and the move
  was deliberate: with an ETL-shaped tool like this one there just isn't much real *domain* to model —
  most of the interesting logic is "do this I/O step, then that one," which a flat service layer
  described as a loose bag of independently-callable classes, each with its own idea of what its
  neighbors' inputs/outputs looked like. Naming the stages and chaining them explicitly (per variant:
  `fetch` → `normalize` → `select` → `crateMavenProject` → `compile` → `publishVariantJarLocal`; then per
  version: `finalizeVersion` installing aggregator POM + `.module`, each stage's output being the
  next one's input as a real domain type) makes the sequence itself the documentation, and made an
  entire stage (`normalize`, see below) visible that used to be buried as a side-effect inside a
  bigger method.

`Main.groovy` is CLI glue only: a small hand-rolled parser (`parseOptions`) turns `args` into a
`--flag -> value` map. `--yaml`, `--local-maven`, and `--cache-dir` take a following value;
`--silent`, `--timestamp`, and `--verbose` are boolean (presence alone sets them, no value
consumed) and feed straight into `Logger.configureSilent(...)`/`Logger.configureTimestamps(...)`/
`Logger.configureVerbose(...)` before anything else runs. Any other
flag, or a value-flag missing its value, exits with an error. `Main` then reads the config itself —
`ReadPackagesConfig.read(yamlFile)` — and hands the resulting `PackagesConfig` to `new
PackagesPipeline(stagingDir, downloadDir, localRepoOverride).publishAll(config)` — see below for
what that does. `Main` hardcodes `stagingDir` to `testprojects/`; `downloadDir` (the second
constructor parameter — its name predates `--cache-dir`, but it's the same directory) defaults to
`downloads/` unless `--cache-dir` overrides it.

Keep `Main` limited to argument parsing/validation and delegation — put orchestration logic in
`PackagesPipeline` (or a new stage/orchestrator alongside it) instead of growing `Main.main` back out.

### The pipeline, stage by stage

`PackagesPipeline` doesn't read the YAML itself — `Main` (or a test) reads it via
`ReadPackagesConfig.read(Path)` first and passes the resulting `PackagesConfig` in, so the pipeline's
own entry point, `publishAll(PackagesConfig)`, first resolves any GitHub-discovered versions, then
narrows each package's versions by its `versionConstraint` (if any — see `FilterPackageVersions`
below), then expands the result into `WorkItem`s and runs each one through `publishVariantJar`, **in parallel**
(`workItems.stream().parallel().map { publishVariantJar(it, ...) }`): fetch → normalize → select →
wrapper project → compile → `publishVariantJarLocal`, stopping early (skipping just that item) if `fetch` returns
`null`. After the parallel pass, for each `group:artifactId:version` that published at least one jar,
`FinalizeVersionPublication.finalizeVersion` builds and installs the aggregator POM and Gradle
`.module` for that version (see stages 10–11 below). If some variants failed, finalization still
runs for the classifiers that succeeded and logs which expected classifiers are missing.

Every work item must be independently processable, with no shared mutable state across items —
this is exactly what `PackageDescription.stagingName()` (`<artifactId>-<classifier>-<version>`)
guarantees: it's what names each item's staging directory and compile output, so it has to include
the version, not just artifactId/classifier. It didn't always — that was a real, since-fixed bug:
two versions of the same package+classifier (e.g. nodejs 24.18.1 and 26.5.1, both linux-x64) used to
share one staging directory and one `target/classes` compile output, which was harmless back when
`publishVariantJar` ran sequentially (each item finished before the next started) but became a genuine
race once processing went parallel — one thread's `deleteRecursively`/file writes could clobber
another's mid-build. `PackagesPipelineTest`'s many-versions-of-one-classifier test guards against a
regression here (verified to actually fail against the old, version-less `stagingName()`).

One item's failure must never take down the whole run — a bad URL, a rate-limited GitHub API call,
or any other exception from any of those six stage calls is caught in `publishVariantJar`, logged via
`logger.error`, and only that item is skipped; every other work item is unaffected. The same
principle applies one stage earlier: `ResolveGithubVersions.resolvePackage` catches a
`GithubReleaseService.listReleaseVersions` failure per *package* (not per work item, since it runs
before expansion) and falls back to that package's original, empty versions list on failure —
which `ExpandPackageVariants` already skips (logged) rather than failing the run — so one repo's
GitHub API problem doesn't block version discovery for every other package.

1. **`ReadPackagesConfig.read(Path) -> PackagesConfig`** — reads the `packages:` map and the
   top-level `github:` section of the YAML file (via SnakeYAML). `publish_repositories` isn't
   modeled yet. A variant declares its binary source as `url:` (`VariantBinary.isDownloadable()`),
   `path:` (`VariantBinary.isLocal()`), or `github_release:` (`VariantBinary.isGithubRelease()`) —
   mutually intended alternatives; a variant with none of the three parses to a value that's none of
   them, rather than failing. A package with no `versions:` list parses to an empty list rather than
   failing, for the same reason — unless `versions:` is the map form `{ from_github: true }`, which
   sets `PackageDefinition.versionsFromGithub` and also leaves `versions` empty (deferred to stage 2).
   `github:` `token:` falls back to `GITHUB_TOKEN`, then `GH_TOKEN`, if blank in the YAML — the
   sibling `username:`/`GITHUB_USER` field is accepted (parsed nowhere, kept only for parity with
   the sample file's shape) since GitHub's REST API authenticates with a bearer token alone. A
   package-level `universal_variant: true|false` (defaulting to `true` when absent — the only
   boolean flag in this codebase that defaults to `true` rather than `false`, so its parsing can't
   use a plain `?:` Elvis fallback without also coercing an explicit `false` back to `true`; it's
   read with an explicit null check instead) sets `PackageDefinition.universalVariant`, threaded
   through `withVersions(...)` like every other field. See stage 11 and "Universal variant" below
   for what it does.

2. **`ResolveGithubVersions.resolve(PackagesConfig) -> PackagesConfig`** — fills in `versions` for
   every package with `versionsFromGithub` set, by calling `GithubReleaseService.listReleaseVersions`
   against that package's `githubRepo` (`owner/repo`); a package without `versionsFromGithub` passes
   through unchanged even if it also declares a `githubRepo` — the two are independent, exactly as
   `sample_files.yaml`'s comment on the `examplecli` entry calls out, since a package's binaries can come
   from GitHub releases without also using GitHub to *discover which versions exist*. Runs first in
   `publishAll`, before `ExpandPackageVariants`, specifically so that stage never has to talk to the
   network itself — it only ever sees an already-resolved versions list, github-discovered or not.
   `GithubReleaseService.listReleaseVersions` excludes both draft and pre-release entries (only real,
   published releases are usable versions) and strips a leading `v` from each tag name (`v2.0.11` →
   `2.0.11`) so that substituting the version back into a `v%VERSION%` `github_release` template
   reconstructs the original tag. Only the first 100 releases (one API page) are considered — no
   pagination yet.

3. **`FilterPackageVersions.filter(PackagesConfig) -> FilterPackageVersions.Result`** — narrows a
   package's versions to the range declared by its `versionConstraint`, e.g. `[4,latest[`.
   `versionConstraint` is parsed only from the `versions:` map's `from_github` form —
   `versions: { from_github: true, constraint: '[4,latest[' }` — never as a top-level key, and
   never alongside an explicit `versions:` list; the two exist together deliberately, since
   narrowing-by-range only makes sense once GitHub discovery has already produced the full
   candidate list `ResolveGithubVersions` (stage 2) resolved. A package with no `versionConstraint`
   passes straight through this stage unchanged.

   The range syntax is standard half-open interval notation: a bracket "pointing into" the range
   (`[` on the left, `]` on the right) is inclusive; a reversed bracket (`]` on the left, `[` on the
   right) is exclusive — so `[4,latest[` keeps everything from `4.0.0` up to, but **excluding**, the
   newest version actually discovered. The `latest` keyword (case-insensitive) is only meaningful as
   the upper bound and is resolved per-package, at filter time, to the maximum of that package's own
   *already-resolved* semver versions — not to some external "latest release" lookup. Both a
   package's real versions and the constraint's own bound strings are parsed with
   [`org.semver4j.Semver#coerce`](https://github.com/semver4j/semver4j)`(String)`, which is
   deliberately lenient about missing components rather than requiring a full `major.minor.patch`:
   a bound like the bare `4` in `[4,latest[` coerces to `4.0.0`, and a real published version like
   `4.13` coerces to `4.13.0` — the same coercion applies to both, so a versionConstraint's bound
   and a package's actual versions are never held to different strictness. Comparison beyond that
   still follows full semver precedence (pre-release ranks below its release, identifiers compared
   per semver's own rules); `semver4j` is a plain Maven Central dependency (`org.semver4j:semver4j`)
   declared directly in `build.gradle`, not something hand-rolled in `domain`.

   versionConstraint assumes semver, leniently: if any of a package's resolved versions doesn't
   coerce to a version at all (e.g. it has no leading digit) — or if the constraint's own bound
   doesn't either — this stage can't safely decide which versions belong in range, so rather than
   guessing it drops the **whole package** (logged via `Logger.error`, and returned as a
   `PackageConversionException` in `Result.errors`) exactly like a bad `github_release` template or
   a failed download drops just its own item elsewhere in the pipeline. `PackagesPipeline.publishAll`
   folds `Result.errors` into the same final error list `publishVariantJar`'s per-item failures already
   populate, so a versionConstraint failure is reported (and affects the process exit code) the same
   way any other package/item failure is.

4. **`ExpandPackageVariants.expand(PackagesConfig) -> List<WorkItem>`** — the pure half of what used to
   be one `PackageResolutionService`: walks every package → version → variant combination and produces
   one `WorkItem` (group, artifactId, version, `VariantBinary`, plus the owning package's `githubRepo`
   and the config's `githubToken`, denormalized here the same way `group`/`artifactId` already are so
   `FetchVariantBinary` needs nothing beyond the work item itself) per combination that has *some*
   usable source declared. Skips (logged, via `Logger.withTag("group:artifactId")`) packages with no
   explicit versions, and variants with none of `url`, `path`, or `github_release`. Deliberately does
   **not** check whether a `path:` variant's file actually exists, or a `github_release` variant's
   asset actually exists on GitHub — those are I/O concerns, and belong to the next stage — so a
   `WorkItem` for a since-deleted local file (or a nonexistent release asset) is still produced here
   and only fails (skipped/thrown, logged) once `FetchVariantBinary` actually looks for it.

5. **`FetchVariantBinary.fetch(WorkItem) -> ResolvedPackageBinary`** (nullable) — the I/O half of the
   old `PackageResolutionService`, merged with what used to be a separately-orchestrated
   `BinaryDownloadService` call. For a `path:` variant it substitutes placeholders and uses the file
   directly if it exists on disk (returns `null`, logged, if it doesn't); for a `url:`/`github_release:`
   variant it first checks whether the destination is already cached (see "Download caching" below)
   before downloading anything. A `url:` variant downloads via `BinaryDownloadService`
   (`java.net.http.HttpClient`, following redirects — plenty of real sources, e.g. a GitHub release
   asset referenced by a plain `url:` rather than `github_release:`, answer with a 302 to a signed
   URL on a different host, not the file itself) into a destination scoped by
   artifactId/version/classifier; a `github_release:` variant resolves the tag/asset name via
   `VariantBinary.resolveGithubAsset(version)` and downloads it via `GithubReleaseService.downloadAsset`
   (using the work item's `githubRepo`/`githubToken`) into the same artifactId/version/classifier
   destination shape, named after the asset instead of a URL's last path segment. Produces a
   `ResolvedPackageBinary` (binaryPath, plus the work item's already-resolved `packaging` —
   `item.packaging`, carried through so `SelectPackagedFiles` sees it downstream) — every variant of
   the same package shares one `artifactId`; what distinguishes them is `VariantBinary.classifier()`
   (`<os>-<arch>[-<release>]`), which lives on the `PackageDescription` computed from the work item
   (`item.packageDescription`, threaded explicitly through every later stage — see the
   `PackageDescription` note above) rather than on the resolved binary itself, and eventually flows
   into `PublishArtifact`'s real Maven `DefaultArtifact` classifier (see below) — the real Maven
   multi-classifier layout, not fabricated per-variant artifactIds.

6. **`NormalizeArchive.normalizeToZip(PackageDescription, ResolvedPackageBinary) -> ResolvedPackageBinary`**
   — promoted from a side-effect buried inside project scaffolding to its own explicit stage between
   fetch and scaffold. See "Archive conversion" below for the detection/conversion details; the stage
   method itself just computes a sibling destination (via `zipFileName`, replacing a recognized
   archive extension with `.zip` rather than appending onto it — `node-v26.5.1-darwin-arm64.tar.gz`
   becomes `...darwin-arm64.zip`, not `...darwin-arm64.tar.gz.zip`), converts into it if
   `NormalizeArchive.isConvertibleArchive` says so, and returns `resolved.withBinaryPath(destination)`
   — or `resolved` unchanged otherwise. The `PackageDescription` parameter is only used to tag its
   log lines (`Logger.withTag(pack)`) — normalization itself never needs the variant's identity.

7. **`SelectPackagedFiles.select(PackageDescription, ResolvedPackageBinary) -> ResolvedPackageBinary`**
   — applies the package's (or variant's) `packaging:` block, if any, to narrow down what actually
   gets bundled: `single_binary_pattern` extracts one matching entry as a standalone executable;
   `include_pattern`/`exclude_pattern`/`ignore_base_dir` rebuild a filtered zip from a directory or
   zip source. A `resolved` with no `packaging` (`resolved.packaging` — set by `FetchVariantBinary`
   from the work item's already-resolved `PackagingSpec`, see stage 5) passes through unchanged; a
   plain-file source also passes through unchanged even with `packaging` configured, since there's
   nothing to select from. Uses `pack.stagingName()` to name any zip/single-binary file it produces
   as a sibling of the original binary.

8. **`CreateWrapperProject.crateMavenProject(PackageDescription, ResolvedPackageBinary) -> WrapperMavenProject`**
   — reshaped from the old `BinaryWrapperProject`, which took a `Map<String, Path>` of named
   resources even though every real call site only ever bundled exactly one; now takes the package's
   identity and its single resolved binary directly (rather than reading identity off the resolved
   binary, which no longer carries one — see the `PackageDescription` note above). Scaffolds a
   Maven-layout project on disk (`src/main/resources`, `src/main/java`, `pom.xml`) under
   `pack.stagingName()` — the internal, filesystem-unique `<artifactId>-<classifier>-<version>`
   identity that keeps two variants (or two versions of the same variant — work items run in
   parallel, see above) from sharing a build directory; it never reaches Maven. The pom, by contrast,
   declares the *real* `artifactId` (this compile-only pom is **not** what gets installed in the
   repository — see stages 10–11).
   Getting the *aggregator* pom's artifactId wrong relative to install coordinates is what breaks
   Gradle's module metadata validation ("bad module name"); the per-variant wrapper pom's artifactId
   must still match the published coordinate too — caught by `GradleConsumerTest`, see below.
   - The bundled resource is zipped if it's a directory (`createZip`); a plain file is copied as-is —
     archive-to-zip conversion no longer happens here, since `NormalizeArchive` already ran first.
   - `pom.xml` is generated with the Maven Model API (`MavenXpp3Writer`), declaring the resources
     directory as an unfiltered build resource.
   - A wrapper entrypoint class is generated from the `BinaryWrapperMain.java` template resource
     (`app/src/main/resources/BinaryWrapperMain.java`) by substituting `%%%CLASS_NAME%%%`,
     `%%%PACKAGE_GROUP%%%`, `%%%PACKAGE_NAME%%%`, `%%%PACKAGE_VERSION%%%`, and
     `%%%PACKAGED_RESOURCES_STRARRAY%%%` placeholders. The generated class name is
     `<CapitalizedArtifactId>JarInstaller` — named after the plain artifactId alone, not the
     classifier/version-qualified staging name, since the class only ever needs to be unique within
     its own project's compile output (each variant compiles to its own separate jar); the bundled
     *resource* file name still embeds the full staging name (os/arch/version) so multiple variants'
     resources never collide on disk.
   - `WrapperClassName.java.txt`
     (`app/src/main/groovy/com/github/joaquimmnetto/binarypublisher/pipeline/WrapperClassName.java.txt`)
     is a hand-written, concrete example of what that template expands to — kept as a `.txt` so neither
     `compileJava` nor `compileGroovy` picks it up (it's non-functional reference documentation, not
     part of the build); keep it in sync with `BinaryWrapperMain.java` if the template's logic changes
     (zip-slip guard, zip-magic-number detection, etc.).

9. **`CompileAndJarProject.compile(WrapperMavenProject) -> BuiltJar`** — compiles and jars the project
   `CreateWrapperProject` just scaffolded, using only `javax.tools.ToolProvider.systemJavaCompiler`
   and `java.util.jar`, so the tool never depends on a Maven installation being present. Output path
   (`target/<stagingName>.jar` — `stagingName` already embeds the version) and layout conventions
   mirror what `mvn package` would produce. Jar entries get a fixed timestamp so rebuilds of identical
   input are byte-reproducible.

10. **`PublishArtifact.publishVariantJarLocal(BuiltJar)` / `.publishVariantJar(...)`** — installs
   (and optionally deploys) **only** the built wrapper jar for one variant (`new
   DefaultArtifact(groupId, artifactId, classifier, "jar", version)`). No pom is published at this
   step — version-level metadata is installed separately once every variant for that version has been
   processed. `publishLocal(BuiltJar)` remains as a deprecated alias for `publishVariantJarLocal`
   (both were named `publishClassifierJarLocal`/`publishClassifierJar` before `PackagesPipeline`
   started passing the already-resolved `PackageDescription`/`ResolvedPackageBinary` pair through
   instead of a single classifier-bearing object).
   Remote deploy mirrors local install semantics when URL/credentials are supplied. Resolves the local
   repo path with Maven's own precedence: `-Dmaven.repo.local` system property →
   `<localRepository>` in `~/.m2/settings.xml` → default `~/.m2/repository`. The local install itself
   is serialized on an instance-level `localInstallLock` — see "Parallel processing" below for why.

11. **`FinalizeVersionPublication.finalizeVersion(...)`** — after the parallel per-variant pass,
    builds version-level metadata from the list of successfully published classified jars, each
    recorded as a `PublishedClassifierJar` (group, artifactId, version, classifier, plus both the
    packaged `artifact` — the `SelectPackagedFiles`-produced binary — and the built `jar` path;
    `GenerateGradleModuleMetadata` reads size/sha512 off `.jar`):
    - **`GenerateAggregatorPom.generate(...)`** writes a `packaging=pom` aggregator with one
      OS-activated Maven profile per published classifier; each profile depends on the matching
      classified jar. Classifier → OS/arch activation is parsed via `PlatformPublication`, except
      for `PackageDescription.UNIVERSAL_CLASSIFIER` (`"universal"`, see below), which gets a
      manual-only profile (`activeByDefault = false`) built directly — `PlatformPublication.parse`
      would throw on it, since it isn't a dash-separated `<os>-<arch>` classifier at all.
    - **`GenerateGradleModuleMetadata.generate(...)`** writes Gradle Module Metadata (`.module`) with
      per-platform `java-api` and `java-runtime` variants (native OS/arch attributes) pointing at
      the same classified jar files, so Gradle can resolve a classifier-free dependency on
      `group:artifact:version`. Classifiers with a release suffix (e.g. `linux-x86_64-musl`), and the
      `universal` classifier, are included in the aggregator POM but omitted from `.module`
      auto-selection (`autoSelectableOnHost`) — `universal` is filtered out before it ever reaches
      `PlatformPublication.parse` (same reasoning as the aggregator POM), rather than being routed
      through `autoSelectableOnHost()`.
    - **`PublishArtifact.publishVersionMetadataLocal(VersionMetadata)`** / `.publishVersionMetadata(...)`
      installs the aggregator pom (`type=pom`, no classifier) and the `.module` artifact (`type=module`)
      under the same `groupId:artifactId:version` directory as the classified jars.
    Staging for generated files lives under `stagingDir/version-metadata/` (see `PackagesPipeline`).
    **`RepublishVersionMetadata`** is a CLI shortcut for the same finalization path when jars already
    exist in a local repo (metadata-only refresh).

### Universal variant (`PackagesPipeline.buildUniversalVariant`)

When a package's `universal_variant` is `true` (the default), publishing that package additionally
produces one extra classified jar per version — classifier `universal` (`PackageDescription
.UNIVERSAL_CLASSIFIER`) — bundling every plain `<os>-<arch>` binary already published for that
version (release-suffixed classifiers like `linux-x86_64-musl` are excluded: disambiguating between
a plain and a release-suffixed build of the same os/arch at consumer install time would need libc
detection this tool doesn't do). This is purely additive — the per-platform classifiers are
published exactly as before — and the `universal` jar is resolvable only via an **explicit**
classifier request (`<classifier>universal</classifier>` in Maven, `classifier = 'universal'` in
Gradle), never auto-selected, since it isn't platform-specific.

`PackagesPipeline.buildUniversalVariant` runs after the parallel per-variant wave, once per
`group:artifactId:version`, right before `finalizeStage.finalizeVersion(...)` for that version — the
same point `expectedByVersion`/`publishedByVersion` are already keyed at this exact granularity (see
"Parallel processing" below). It needs no new fetch/normalize/select work: it reuses each already-
published variant's `PublishedClassifierJar.artifact` (the `SelectPackagedFiles`-produced binary)
directly, wrapping each back into a `ResolvedPackageBinary`. If it succeeds, the resulting
`PublishedClassifierJar` (classifier `universal`) is appended into `publishedByVersion` before
`finalizeVersion` runs, so the aggregator POM/`.module` generation above see it too. Like every other
per-item step in this pipeline, a failure here is caught and logged rather than propagated — a
broken universal build must never take down the per-platform jars or version finalization.

`CreateWrapperProject.crateUniversalMavenProject(PackageDescription, Map<String, ResolvedPackageBinary>)`
is the multi-resource counterpart to `crateMavenProject` — a deliberately separate method (not an
overload) so the existing single-resource path and its template stay untouched. Each bundled
classifier's resource is named after `new PackageDescription(group, artifactId, version,
classifier).stagingName()` (the same naming convention single-variant jars already use), guaranteeing
no collisions. Its generated class name is `<CapitalizedArtifactId>UniversalJarInstaller` — the
same artifactId-only convention as the per-variant entrypoint, minus the version that would
otherwise come from `pack.stagingName()` (the `universal` classifier itself never varies, so only
the version would differ between installer classes without this). Its entrypoint is generated from
a **second** template,
`app/src/main/resources/UniversalWrapperMain.java`, a fork of `BinaryWrapperMain.java` that keeps
the exact same zip-vs-executable extraction logic but replaces the hardcoded
`PACKAGED_RESOURCES[0]` with a `Map<String, String>` (classifier → resource name, substituted via
`%%%PACKAGED_RESOURCES_MAP_ENTRIES%%%`) plus new runtime OS/arch detection — `detectedOs()`/
`detectedArch()`, a Java port of `VariantBinary.normalizeOs`/`normalizeArch` (Groovy, build-time
only). This is intentional, manually-synced duplication, the same convention already used for
`WrapperClassName.java.txt`'s relationship to `BinaryWrapperMain.java` — `UniversalWrapperMain.java`
runs standalone at consumer install time and has no way to depend on the Groovy build-time code, so
if `normalizeOs`/`normalizeArch` ever gain new OS/arch aliases, check `detectedOs`/`detectedArch`
too.

### Parallel processing (`PackagesPipeline.publishVariantJar`)

Work items run concurrently (`workItems.stream().parallel().map { publishVariantJar(...) }`), not one
at a time — fetch/normalize/select/scaffold/compile for different items can overlap freely, since each
item's `PackageDescription.stagingName()` (`<artifactId>-<classifier>-<version>`) gives it its own staging directory
and compile output. Version finalization (`finalizeVersion`) runs after the parallel wave, once per
`group:artifactId:version`. One thing parallelizing the per-variant loop does *not* make safe on
its own: a local Maven repository is not designed for concurrent installs of the same
groupId:artifactId, even from otherwise-independent `RepositorySystem` instances (each
`PublishArtifact` install call creates its own) — installing updates a shared, artifact-level
`maven-metadata-local.xml` (the file listing that artifactId's available versions) via
read-merge-write, and that cycle has no locking of its own. This was a real, confirmed bug: running
~30 versions of one artifactId through the real pipeline in parallel corrupted that metadata file
(invalid trailing XML) and silently dropped roughly half the versions from it — multiple classifiers
of one artifactId+version racing the same way. Fixed by `PublishArtifact.localInstallLock`, an
instance-level lock around each `repoSystem.install(...)` call (not `deploy()` — a remote registry
is a separate server expected to handle concurrent uploads itself) — `PackagesPipeline` shares one
`PublishArtifact` instance across every work item, so this correctly serializes installs
pipeline-wide while leaving every other stage fully concurrent. `PublishArtifactTest`'s
many-versions-concurrently test is a direct regression test for this (confirmed to actually fail,
non-deterministically but reliably across repeated runs, without the lock); `PackagesPipelineTest`'s
equivalent end-to-end test covers the same thing through the real pipeline.

⚠️ Known, undefended edge case: two `variant_binaries` entries that resolve to the *same* classifier
for the same package/version (a YAML authoring mistake — nothing currently rejects it) produce two
work items that collide on the same `stagingName()`/staging directory and race each other's
scaffold/compile file writes. Each failure is caught and logged rather than crashing the run or
corrupting an unrelated item (per-item resilience, see below), and typically one of the two still
succeeds, but which one is not deterministic. This is a config-authoring ambiguity — two variants
legitimately claiming the same classifier don't have a well-defined "correct" outcome even outside
of concurrency — so it's called out here rather than fixed; deduplicating/validating
`variant_binaries` at the config level would be the real fix if it ever matters in practice.

### Download caching

`FetchVariantBinary` treats its `downloadDir` (see `--cache-dir` above) as a persistent cache for
`url:` and `github_release:` variants, not just a scratch directory: since a given
artifactId/version/classifier/filename combination always names the same content, `fetchRemote`/
`fetchGithub` each check `Files.exists(destination)` first and, if it's already there, reuse it
directly (logged at info level, symmetric with the "Downloading ..." line it replaces) instead of
making a network call at all. This is safe *only* because a file is never allowed to appear at that
path except as the result of a fully successful download — `BinaryDownloadService.download` and
`GithubReleaseService.downloadAsset` both download to a sibling `<name>.part` file first and only
`Files.move` it into place afterwards (cleaning up the `.part` file in a `finally` either way).
Without that, a download interrupted partway through a previous run (network drop, process killed)
could leave a truncated file sitting exactly at the cache path, and a later run would treat that
corrupt leftover as a permanent, silently-wrong cache hit forever instead of retrying it.

There's no cache invalidation beyond "does the file exist" — correct, since a specific version's
release asset or URL is expected to be immutable; if a source ever republishes different bytes
under the same version, the fix is deleting the stale file (or pointing `--cache-dir` elsewhere),
not something this tool detects automatically. `path:` variants aren't cached at all — a `path:`
already *is* the source (a file the user provides directly), not something to fetch and remember.

⚠️ Any test that drives `Main` end to end (`AppTest`) — or otherwise constructs a `PackagesPipeline`/
`FetchVariantBinary` without an explicit, `@TempDir`-scoped download directory — must pass one
anyway, precisely *because* caching now makes stale on-disk content from an earlier run observable:
a test asserting "downloads from the URL" can silently start asserting "reuses the cache" instead if
two test runs share a real, persistent directory. `AppTest` learned this the hard way once already
(see its `--cache-dir cacheDir` on every `Main.main(...)` call, `cacheDir` being a `@TempDir`) — this
is exactly the same class of hermeticity concern `--local-maven`/`localRepo` already existed for.

### GitHub release integration (`GithubReleaseService`)

`GithubReleaseService` (used by both `ResolveGithubVersions` and `FetchVariantBinary`) talks to
GitHub's REST API (`api.github.com` by default — the base URL is a constructor parameter
specifically so tests can point it at a local fixture instead of the network) for two things:

- **`listReleaseVersions(repo, token) -> List<String>`** — `GET /repos/{repo}/releases?per_page=100`,
  filters out `draft`/`prerelease` entries, and strips a leading `v` from each `tag_name`.
- **`downloadAsset(repo, GithubAssetRef, destination, token) -> Path`** — first
  `GET /repos/{repo}/releases/tags/{tag}` to find the numeric asset id matching `assetName` among
  that release's `assets`, then `GET /repos/{repo}/releases/assets/{id}` with
  `Accept: application/octet-stream` to fetch the actual bytes.

Both requests carry `Authorization: Bearer {token}` when a token is available — this is the only
auth GitHub's REST API needs; there's no username/password variant to wire up. The asset-download
request is the one subtle part: GitHub answers it with a redirect to a signed, short-lived URL on
a *different host* (object storage), and `HttpClient`'s default redirect handling already strips
the `Authorization` header on a cross-host redirect — which is exactly what's wanted, since the
signed URL is self-authorizing and forwarding a bearer token to it would do nothing but leak it. No
extra code was needed to get this right; it would be easy to *break* by switching to a client/request
config that forwards headers unconditionally across redirects.

JSON responses are parsed with `groovy.json.JsonSlurper` — already pulled in transitively by the
`groovy-all` umbrella dependency, so no new library was added for this.

Known, deliberate limitations (documented rather than built around, since there was no concrete
need driving them yet):

- No pagination past the first 100 releases when listing — a repo with more releases than that
  simply won't offer the older ones as candidate versions.
- `GithubReleaseServiceTest` runs against a loopback `HttpServer` fixture that plays the GitHub API
  (same technique `AppTest` uses for plain HTTP downloads) rather than the real network — unlike the
  Maven/Gradle consumer tests, there's no live-network integration test against the real GitHub API,
  to avoid a flaky, rate-limit-prone test suite.
- `ReadPackagesConfigTest`'s env-fallback case only asserts the token is `null` when
  `GITHUB_TOKEN`/`GH_TOKEN` aren't already set in the running environment — CI systems (GitHub
  Actions in particular) often export `GITHUB_TOKEN` automatically, so the assertion is skipped
  rather than failed outright when either is present, to avoid a test that's flaky specifically in CI.

### Archive conversion (`NormalizeArchive`)

A downloaded/local variant binary that's really a tar.gz, tar.xz, or 7z archive
(`isConvertibleArchive(Path)`) gets extracted and re-packed as a genuine zip before bundling — not
left as-is — because `BinaryWrapperMain.java`'s only signal for "should this resource be extracted
as a folder at install time, or installed as a plain executable" is a zip-magic-number check
(`isZipFile`), which a tar/xz/7z archive's bytes would fail. Anything else (a plain file, or an
already-`.zip` file) passes straight through `normalize()` unchanged.

Detection is **by real content signature**, not filename, for xz and 7z — both have an unambiguous
magic number, so `isXz`/`isSevenZip` read the file's first bytes and check them via
commons-compress's own `matches(byte[], int)` detectors (`XZCompressorInputStream.matches`,
`SevenZFile.matches`), regardless of what the file is named. gzip is the exception: its magic
number only proves "this is gzip-compressed data," not "this is specifically a tar archive inside"
— a `.gz` is just as often a single compressed file as it is a tar archive, and there's no way to
tell those two cases apart from the outer gzip signature alone (confirming it's *tar* underneath
would mean decompressing first and checking tar's own header, which sits 257 bytes in and isn't
present in every tar variant — at that point you're most of the way through doing the extraction
speculatively just to decide whether to do it). So `isTarGz` requires **both** the conventional
`.tar.gz`/`.tgz` extension *and* a real gzip signature (`GzipCompressorInputStream.matches`) before
treating it as a tar. `matchesSignature` reads a small (`SIGNATURE_SIZE = 12` byte) header and returns `false`
outright for anything that isn't a regular, readable file — checking `isConvertibleArchive` against
a nonexistent path is safe and simply returns `false` rather than throwing.

This is the one place in the project that reaches for 3rd-party libraries on purpose (everything
else — YAML, HTTP, logging, XML/pom writing aside — deliberately avoids them): `.tar.gz`/`.tgz` only
needs gzip, which `java.util.zip.GZIPInputStream` handles natively, but the JDK has **no** TAR
reader/writer at all, and **no** XZ/LZMA2 support whatsoever — hand-rolling a correct LZMA2 decoder
isn't a reasonable ask for a packaging tool. `org.apache.commons:commons-compress` supplies the TAR
and 7z (`SevenZFile`) readers plus the `matches()` signature detectors used above; `org.tukaani:xz`
supplies the actual XZ/LZMA2 decoder that both commons-compress (for signature detection) and this
stage (for the real decompression, via `XZInputStream`) delegate to — it's declared directly
rather than left as an implicit transitive dependency. Two API quirks worth knowing if you touch
this code: `SevenZFile` does *not* implement `InputStream` (no `transferTo` shortcut — read via its
own `read(byte[])` after `getNextEntry()`), while `TarArchiveInputStream` does (via
`ArchiveInputStream extends FilterInputStream`).

⚠️ A fixture that fetches/serves a fake binary named with a `.tar.gz`/`.tgz` extension but isn't
real gzip content is safe now — the extension+signature `&&` in `isTarGz` means it correctly falls
through to plain-copy instead of trying (and failing) to decode it — but a fixture named `.7z`,
`.tar.xz`, or `.txz` needs to actually **be** valid content in that format, since xz/7z detection
no longer looks at the extension at all. This is exactly what bit `AppTest` and the old
`PackagesPublishingServiceTest` once already (their fixture URLs were `.tar.gz`-named purely for
cosmetic realism, serving plain fake-text bytes) — now fixed by that same `&&`, though their fixture
URLs were also renamed to a neutral `.bin` extension for clarity. See `NormalizeArchiveTest` for both
the positive (`createTarGz`/`createTarXz`/`createSevenZip` helpers building real archives) and negative
(wrong-extension, wrong-content) cases, and `PackagesPipelineTest`'s end-to-end tar.gz-to-nested-zip
test.

### Other files

- `sample_files.yaml` is a config sample: a YAML file describing multiple packages/versions/OS-arch
  variants, GitHub credentials, and remote publish targets (with secrets referenced by name, not
  embedded). Variant os/arch/release map to a real Maven classifier (`<os>-<arch>[-<release>]`, the
  `os-maven-plugin` / `com.google.osdetector` convention) rather than to any templating in the
  package key. The `packages:` and top-level `github:` sections are parsed by `ReadPackagesConfig`;
  `publish_repositories` is not modeled yet.
- `packages.yaml` is the same shape as `sample_files.yaml`, but every URL/repo in it was verified
  (as of the date it was last updated — see its own comments) to actually resolve: real Node.js/
  .NET SDK/Ruby/`python-build-standalone` download URLs plus a real public GitHub repo
  (`ccache/ccache`) for the `github_release`/`from_github`/`versionConstraint` example — also the
  only entry with `universal_variant` explicitly set (`true`, its own default, kept explicit here as
  documentation). Runnable as-is via `./gradlew run --args="--yaml packages.yaml --local-maven
  <path>"` — unlike `sample_files.yaml`, which is illustrative only and not meant to be run directly.
- `Sample.groovy` (`app/src/main/groovy/com/github/joaquimmnetto/binarypublisher/Sample.groovy`, no
  subpackage) is scratch/WIP code referencing a `NodeJarResource` class that does not exist anywhere
  in the codebase. It compiles (Groovy resolves unknown symbols lazily) but would throw at runtime if
  invoked — treat it as non-functional, not part of the working pipeline.

## Logging

`com.github.joaquimmnetto.binarypublisher.logging.Logger` is a minimal, dependency-free stdout/stderr
logger — no SLF4J/Log4j, per
an explicit decision to keep this small. It's a static utility (`Logger.info(msg)`, `Logger.verbose(msg)`,
`Logger.error(msg)`, `Logger.configureSilent(boolean)`, `Logger.configureTimestamps(boolean)`,
`Logger.configureVerbose(boolean)`) rather than an injected collaborator, specifically so that deeply
nested call sites — including the anonymous `RepositoryListener`/`TransferListener` inner classes in
`PublishArtifact`, which are built by `protected static` factory methods with no instance to inject
into — can log without threading a `Logger` instance through every constructor.

- `Logger.info` is suppressed when silenced; `Logger.error` always writes to stderr regardless of the
  silent flag — `--silent` only quiets non-error output, per the CLI contract.
- `Logger.verbose` (`--verbose`) is additional, finer-grained detail below info level — every major
  operation each pipeline stage performs, not just the skip/failure/success cases info-level logging
  already covers. It's still subject to `--silent`, the same as info: silent's contract is "quiet all
  non-error output," not "quiet most of it," so `--silent --verbose` together log nothing but errors,
  same as `--silent` alone (see `AppTest`'s test for this exact combination).
- `Logger.configureTimestamps(true)` prefixes every line (info and error alike) with the current
  `Instant.now()` (ISO-8601, UTC), one timestamp per `println` call — so on a multi-line log burst
  each line gets its own timestamp, not one shared for the batch.
- **`TaggedLogger`** (`Logger.withTag(String tag)`, or `Logger.withTag(PackageDescription pack)` —
  equivalent to `withTag(pack.fullName)`) wraps a tag in `[brackets]` between the timestamp and the
  message: `<timestamp> [tag] message`. It's a thin wrapper — `TaggedLogger.info`/`.verbose`/`.error`
  just prepend `"[${tag}] "` to the message and delegate to the static `Logger`, so it inherits
  silent/timestamp/verbose behavior automatically rather than duplicating it. Every
  package-processing log line is tagged, created fresh per package/variant rather than cached:
  `ResolveGithubVersions` and `ExpandPackageVariants` tag with `group:artifactId` (one tag per config
  entry, shared across that package's versions/variants, since resolve/expand-level messages aren't
  variant-specific until a classifier is picked); `FetchVariantBinary`, `NormalizeArchive`,
  `SelectPackagedFiles`, `CreateWrapperProject`, `CompileAndJarProject`, and `PublishArtifact` (via a
  `tag` parameter threaded into `repositoryListener`/`transferListener`) all tag with the variant's
  full `PackageDescription` (`group:artifactId:version:classifier`) since each of their calls handles
  exactly one resolved/scaffolded variant — computed once, from the work item, as
  `item.packageDescription` and passed down explicitly rather than rebuilt per stage.
  `PackagesPipeline.publishVariantJar` builds one more such tagged logger per work item, logging a
  breadcrumb before each stage call (`-> Starting fetch`, `-> Starting normalize`, ...) so `--verbose`
  output shows *where in the pipeline* a given item currently is without cross-referencing every
  stage's own log lines.

Both `silent`, `timestamps`, and `verboseEnabled` are process-wide static state on `Logger`. Tests
that flip any of them via `configureSilent(true)`/`configureTimestamps(true)`/`configureVerbose(true)`
must reset them in a `cleanup:` block (see `LoggerTest`, `TaggedLoggerTest`, and `AppTest`'s
`--silent`/`--timestamp`/`--verbose` tests) — forgetting to would leak the setting into whichever
spec runs next in the same JVM.

## Consumer tests (`com.github.joaquimmnetto.binarypublisher.consumer`)

`MavenConsumerTest` and `GradleConsumerTest` prove, end to end, that an artifact this tool publishes
is actually consumable by a real downstream build — via an explicit classifier in the dependency
notation, via the real OS-detection plugin each ecosystem uses for this exact use case
(`kr.motd.maven:os-maven-plugin` for Maven, `com.google.osdetector` for Gradle), via Gradle Module
Metadata (classifier-free dependency with native OS/arch attributes on the configuration), and via
Maven inheritance from the published aggregator POM (child project with `<parent>` pointing at the
published coordinate). Unlike the rest of the suite, these are genuinely real integration tests, not
hermetic/offline ones:

- **They need network access** — Maven Central (to download the Maven distribution the first time,
  and `os-maven-plugin`/`maven-dependency-plugin`/`maven-help-plugin`) and the Gradle Plugin Portal
  (`com.google.osdetector`). They run as part of the normal `./gradlew test`/`build`, so those tasks
  now require network the first time (subsequent runs are fast — see caching below).
- **`MavenDistribution`** (test support,
  `app/src/test/groovy/com/github/joaquimmnetto/binarypublisher/consumer/`) downloads a real
  Apache Maven 3.9.9 distribution and caches it under `build/test-tools/` (gitignored via the existing
  `build` rule, wiped by `./gradlew clean`) — there's no system-installed `mvn` to rely on. It also
  hands out a persistent `-Dmaven.repo.local` cache dir under the same folder so `mvn`'s own plugin
  downloads (dependency-plugin, help-plugin, the os-maven-plugin extension) aren't repeated every run.
- **`GradleConsumerTest`** uses Gradle TestKit (`testImplementation gradleTestKit()`) to run real
  nested Gradle builds via `GradleRunner`, applying the actual `com.google.osdetector` plugin
  (resolved from the Gradle Plugin Portal, cached by Gradle's normal plugin cache — no custom caching
  needed). Adding `gradleTestKit()` bundles the Gradle distribution's own Groovy (4.0.32 for Gradle
  9.6.1), which conflicts at classload time ("Conflicting module versions") with a differently-versioned
  `groovy-all` already on the same classpath from the `groovy` plugin — that's why `libs.versions.toml`
  pins `groovy-all` to `4.0.32` to match. If the Gradle version this project builds with ever changes,
  re-check that alignment.
- Each spec's `setupSpec()` probes the *real* tool for its own detected classifier (`mvn
  help:evaluate -Dexpression=os.detected.classifier` / a throwaway Gradle build that prints
  `osdetector.classifier`) rather than assuming a value or cross-trusting the other tool's plugin, then
  publishes a test artifact under that exact classifier (plus a second, fixed `demo-classifier` for
  the explicit-classifier scenario) via `ConsumerTestPublishSupport.publishClassifiersWithMetadata`
  — the same production path the real pipeline uses (classified jar install, then
  `FinalizeVersionPublication`), into a temp local repo, never touching a real `~/.m2` or the
  project's own `testprojects/`/`downloads/`.
- Both real builds are driven by copying the resolved dependency to a known directory
  (`dependency:copy-dependencies` for Maven, a `Copy` task from `configurations.compileClasspath` for
  Gradle) and asserting the expected classifier-suffixed jar filename exists there — proof the actual
  build tool resolved the actual artifact, not just that some API call didn't throw.
- A Groovy pitfall worth knowing if you touch these: `ProcessBuilder` needs a real `List<String>`, and
  a GString from string interpolation (e.g. `"-Dmaven.repo.local=${x}"`) is not a `java.lang.String` —
  passing one in throws `ArrayStoreException` deep inside `ProcessBuilder.start()`. `MavenConsumerTest`
  guards against this with `.collect { it.toString() }` before constructing the command list.
