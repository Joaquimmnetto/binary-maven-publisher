# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A tool that wraps an arbitrary binary (or directory of binaries) into a synthetic Maven artifact and
publishes it to a local (`~/.m2`) or remote Maven repository — so a non-JVM binary (a native tool, a
node/python/dotnet distribution, etc.) can be depended on like a normal Maven artifact. The generated
artifact's jar contains no real logic beyond an installer: the bundled resource itself, plus a small
generated Java class that extracts it to disk at consumer install time.

Single-module Gradle project (`app`), source written in Groovy targeting the Java 17 toolchain.

## Commands

- Build: `./gradlew build`
- Compile only: `./gradlew compileGroovy`
- Run all tests: `./gradlew test`
- Run a single test class: `./gradlew test --tests "org.example.cli.AppTest"`
- Run the CLI: `./gradlew run --args="--yaml <packages-file> [--local-maven <local-maven-repo-path>] [--silent] [--timestamp]"`
  (`application.mainClass` in `build.gradle` points at `org.example.cli.Main`
  (`app/src/main/groovy/org/example/cli/Main.groovy`), the real entry point). `--yaml` is required;
  `--local-maven`, `--silent`, and `--timestamp` are optional and all flags can appear in any order.

⚠️ Running `Main` without `--local-maven` installs every built jar+pom into the **real local Maven
repository (`~/.m2/repository`)** on whatever machine runs it, and generates project/download
directories under `testprojects/` and `downloads/` (both gitignored). Pass `--local-maven <path>` to
install into a sandboxed local repo instead — it flows through to `MavenPublishingService`'s
constructor (`localRepoOverride`), which takes priority over `-Dmaven.repo.local`, `~/.m2/settings.xml`, the
`~/.m2/repository` default, and (if the config ever grows one) any local-repo setting in the YAML
itself — nothing else in the resolution chain is allowed to override an explicit `--local-maven`.
`AppTest` uses Spock's `@TempDir` for this so it never touches the real `~/.m2`; it also spins up a
loopback-only `com.sun.net.httpserver.HttpServer` fixture so it never hits the real network either.

## Architecture

Source is split into four packages under `org.example`, mirrored by the test tree:

- **`cli`** — argument parsing and delegation only (`Main.groovy`). Nothing else should live here.
- **`domain`** — plain data objects (no I/O, no logging): `PackagesConfig`, `PackageDefinition`,
  `VariantBinary`, `ResolvedPackageBinary`.
- **`logging`** — `Logger` (see below), the one piece of cross-cutting infrastructure everything else
  is allowed to call directly rather than receive via constructor injection.
- **`service`** — everything that does actual work: `PackagingService`, `BinaryWrapperProject`,
  `JarBuildService`, `MavenPublishingService`, `PackagesConfigService`, `PackageResolutionService`,
  `BinaryDownloadService`, `PackagesPublishingService`, plus `WrapperClassName.java` (a reference file,
  see below). Class names describe an action/role (`...Service`, or a verb-ish noun like
  `BinaryWrapperProject`), not a thing being modeled — contrast with `domain`. Methods are named for
  what they do (`read`, `resolve`, `download`, `buildJar`, `publish`, `packageAndPublish`, `publishAll`)
  rather than a generic `execute()`. Anything that varies per call is a method parameter, not
  constructor state — e.g. `JarBuildService.buildJar(projectRoot, artifactId, version)` takes
  `projectRoot` as an argument rather than being constructed with it, since a single instance builds
  many projects over its lifetime. Constructor parameters are for config/collaborators that stay fixed
  across calls (e.g. `MavenPublishingService(localRepoOverride)`). Services collaborate with each other
  via constructor injection (e.g. `PackagingService` takes a `JarBuildService` and constructs its own
  `MavenPublishingService(localRepoOverride)`; `PackageResolutionService` takes a
  `BinaryDownloadService`; `PackagesPublishingService` takes both a `PackagesConfigService` and a
  `PackageResolutionService`), which is also how tests substitute fakes without touching the network.
  One Groovy gotcha to know about: a constructor parameter's default value expression must not
  reference another parameter that is *itself* defaulted (Groovy generates one overload per dropped
  trailing default, and the shorter overloads don't have that other parameter in scope) — build such
  values in the constructor body instead, as `PackagingService` and `PackagesPublishingService` both do
  for their `MavenPublishingService`/`PackagingService` collaborators.

`Main.groovy` is CLI glue only: a small hand-rolled parser (`parseOptions`) turns `args` into a
`--flag -> value` map. `--yaml` and `--local-maven` take a following value; `--silent` and
`--timestamp` are boolean (presence alone sets them, no value consumed) and feed straight into
`Logger.configureSilent(...)`/`Logger.configureTimestamps(...)` before anything else runs. Any other
flag, or a value-flag missing its value, exits with an error. `Main` then calls `new
PackagesPublishingService(stagingDir, downloadDir, localRepoOverride).publishAll(yamlFile)` — see the
next section for what that does. `Main` hardcodes `stagingDir` to `testprojects/` and `downloadDir` to
`downloads/`.

Keep `Main` limited to argument parsing/validation and delegation — put orchestration logic in
`PackagesPublishingService`/`PackagingService` (or a new service alongside them) instead of growing
`Main.main` back out. There used to also be a binary-file CLI mode (`<path-to-binary>
<full.package.name> <package-version>`, no YAML involved) calling `PackagingService` directly from
`Main`; it was removed in favor of `--yaml` as the only entry point, but `PackagingService` itself
remains (used internally by `PackagesPublishingService`, and still covered by its own
`PackagingServiceTest`).

`PackagingService.packageAndPublish()` runs the three pipeline stages, one class each, in sequence:

1. **`BinaryWrapperProject`** — given a group/name/artifactId/version and a map of resource name →
   source path, scaffolds a Maven-layout project on disk (`src/main/resources`, `src/main/java`,
   `pom.xml`). `name` and `artifactId` are deliberately separate fields: `name` is the
   filesystem-unique staging identity (directory name, resource key, generated wrapper class name —
   `PackagingService` passes its `stagingName` here); `artifactId` is the *real* Maven artifactId the
   pom declares. Getting this wrong (declaring `name` as the pom's artifactId) is a real bug this
   project shipped and fixed: Maven's own resolver doesn't check that a pom's self-described
   artifactId matches the coordinate it was installed under (Aether installs by the explicit
   `DefaultArtifact` coordinates you give it, not by parsing the pom), but Gradle's module metadata
   validation does, and fails resolution with "bad module name" if they mismatch — caught by
   `GradleConsumerTest`, see below.
   - Each bundled resource is zipped if it's a directory (`createZip`); if it's a file matching a
     `tar.gz`/`tgz`/`tar.xz`/`txz`/`7z` extension it's extracted and re-packed as a real zip via
     `ArchiveConversionService` (see below); anything else is copied as-is. Placed under
     `src/main/resources` either way.
   - `pom.xml` is generated with the Maven Model API (`MavenXpp3Writer`), declaring the resources
     directory as an unfiltered build resource.
   - A wrapper entrypoint class is generated from the `BinaryWrapperMain.java` template resource
     (`app/src/main/resources/BinaryWrapperMain.java`) by substituting `%%%CLASS_NAME%%%`,
     `%%%PACKAGE_GROUP%%%`, `%%%PACKAGE_NAME%%%`, `%%%PACKAGE_VERSION%%%`, and
     `%%%PACKAGED_RESOURCES_STRARRAY%%%` placeholders. The generated class name is
     `<CapitalizedArtifactName>WrapperMain`.
   - `WrapperClassName.java` (`app/src/main/groovy/org/example/service/WrapperClassName.java`) is a
     hand-written, concrete example of what that template expands to — keep it in sync with
     `BinaryWrapperMain.java` if the template's logic changes (zip-slip guard, zip-magic-number
     detection, etc.).

2. **`JarBuildService`** — compiles and jars the project `BinaryWrapperProject` just scaffolded, using
   only `javax.tools.ToolProvider.systemJavaCompiler` and `java.util.jar`, so the tool never depends on
   a Maven installation being present. Output path (`target/<stagingName>-<version>.jar`, where
   `stagingName` is `PackagingService`'s internal `<artifactId>-<classifier>` staging key — see below,
   not the real Maven artifactId) and layout conventions mirror what `mvn package` would produce, since
   `MavenPublishingService` publishes it next. Jar entries get a fixed timestamp so rebuilds of
   identical input are byte-reproducible.

3. **`MavenPublishingService`** — publishes the jar+pom using the Maven Resolver (Aether) libraries
   directly (no Maven installation required), with the variant's classifier as a real
   `DefaultArtifact` attribute (`new DefaultArtifact(groupId, artifactId, classifier, "jar", version)`)
   — the classifier applies only to the jar; the pom artifact is always built with
   `classifier=null`, since one pom describes the groupId:artifactId:version as a whole, not one
   variant. Always installs to the local repository first (mirroring `mvn deploy` semantics), then
   optionally deploys to a remote repository if credentials/URL are supplied. Resolves the local repo
   path with Maven's own precedence: `-Dmaven.repo.local` system property → `<localRepository>` in
   `~/.m2/settings.xml` → default `~/.m2/repository`.

### Archive conversion (`ArchiveConversionService`)

A downloaded/local variant binary that's really a tar.gz, tar.xz, or 7z archive
(`isConvertibleArchive(Path)`) gets extracted and re-packed as a genuine zip before bundling — not
left as-is — because `BinaryWrapperMain.java`'s only signal for "should this resource be extracted
as a folder at install time, or installed as a plain executable" is a zip-magic-number check
(`isZipFile`), which a tar/xz/7z archive's bytes would fail. Anything else (a plain file, or an
already-`.zip` file) passes through `BinaryWrapperProject`'s existing copy-as-is path unchanged —
`ArchiveConversionService` is only ever invoked for the archive-shaped case.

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
service (for the real decompression, via `XZInputStream`) delegate to — it's declared directly
rather than left as an implicit transitive dependency. Two API quirks worth knowing if you touch
this code: `SevenZFile` does *not* implement `InputStream` (no `transferTo` shortcut — read via its
own `read(byte[])` after `getNextEntry()`), while `TarArchiveInputStream` does (via
`ArchiveInputStream extends FilterInputStream`).

⚠️ A fixture that fetches/serves a fake binary named with a `.tar.gz`/`.tgz` extension but isn't
real gzip content is safe now — the extension+signature `&&` in `isTarGz` means it correctly falls
through to plain-copy instead of trying (and failing) to decode it — but a fixture named `.7z`,
`.tar.xz`, or `.txz` needs to actually **be** valid content in that format, since xz/7z detection
no longer looks at the extension at all. This is exactly what bit `AppTest` and
`PackagesPublishingServiceTest` once already (their fixture URLs were `.tar.gz`-named purely for
cosmetic realism, serving plain fake-text bytes) — now fixed by that same `&&`, though their fixture
URLs were also renamed to a neutral `.bin` extension for clarity. See `ArchiveConversionServiceTest`
for both the positive (`createTarGz`/`createTarXz`/`createSevenZip` helpers building real archives)
and negative (wrong-extension, wrong-content) cases, and `PackagingServiceTest`'s end-to-end
tar.gz-to-nested-zip test.

### Declarative config pipeline (what `Main` actually runs)

This pipeline reads a declarative packages config (see `sample_files.yaml`) and publishes every
package/version/variant it can fully resolve.

- **Domain model**: `PackagesConfig` (list of `PackageDefinition`) → `PackageDefinition` (group,
  `artifactId`, `versions`, list of `VariantBinary`) → `VariantBinary` (os/arch/release, plus either a
  `urlTemplate` or a `pathTemplate` — see below). `artifactId` is used verbatim — there's no
  `%OS%`/`%ARCH%` templating in the package key (there used to be; it was removed in favor of using
  Maven's actual classifier mechanism, see next paragraph). Every variant of a package shares that one
  `artifactId`; what distinguishes them is `VariantBinary.classifier()` (`<os>-<arch>[-<release>]`),
  computed fresh per variant, never stored on the package.
- **Classifiers actually count now**: `PackageResolutionService` carries each variant's classifier
  into `ResolvedPackageBinary.classifier`, `PackagingService.packageAndPublish(...)` takes it as an
  explicit parameter, and `MavenPublishingService` passes it straight into `DefaultArtifact` (see
  above) — so `mytool` linux and windows variants of the same version install as
  `mytool-1.0.0-linux-x64.jar` / `mytool-1.0.0-windows-x64.jar` under one shared `mytool-1.0.0.pom`,
  the real Maven multi-classifier layout, not as two artifacts with different fabricated artifactIds.
  `PackagingService` still needs a filesystem-unique name per variant for its staging directory/
  resource key/generated wrapper class (two variants can't share a build directory) — that's the
  internal `stagingName = "<artifactId>-<classifier>"` mentioned above; it never reaches Maven.
- **`PackagesConfigService`** — reads only the `packages:` map of the YAML file (via SnakeYAML) into a
  `PackagesConfig`. Other top-level sections (`publish_repositories`, `github`) aren't modeled yet. A
  variant declares its binary source as either `url:` (`VariantBinary.isDownloadable()`) or `path:`
  (`VariantBinary.isLocal()`) — mutually intended alternatives; if a variant has neither (e.g. the
  `uvm` entries, which only declare a `github_release` asset path) it parses to a value that's neither,
  rather than failing — there's no version-from-GitHub or GitHub-asset-download support yet. A package
  with no `versions` list parses to an empty list rather than failing, for the same reason.
- **`PackageResolutionService`** — walks every package → version → variant combination. For a `path:`
  variant it substitutes placeholders and uses the file directly if it exists on disk (skipping,
  logged, if it doesn't); for a `url:` variant it delegates to `BinaryDownloadService`; a variant with
  neither is skipped and logged. Produces a `ResolvedPackageBinary` (binaryPath, group, artifactId,
  version, classifier) per resolved variant — the exact shape `PackagingService.packageAndPublish()`
  takes.
- **`BinaryDownloadService`** — fetches one variant's URL to disk via `java.net.http.HttpClient`. Not
  invoked at all for `path:` variants.
- **`PackagesPublishingService`** — the top-level orchestrator `Main --yaml` calls: reads the config via
  `PackagesConfigService`, resolves+downloads via `PackageResolutionService`, then hands each resulting
  `ResolvedPackageBinary` (including its classifier) to its own `PackagingService(stagingDir,
  localRepoOverride)` instance for packaging and local-repo publishing.

### Other files

- `sample_files.yaml` is a config sample sketching a not-yet-implemented declarative mode: a YAML file
  describing multiple packages/versions/OS-arch variants and remote publish targets (with secrets
  referenced by name, not embedded). Variant os/arch/release map to a real Maven classifier
  (`<os>-<arch>[-<release>]`, the `os-maven-plugin` / `com.google.osdetector` convention) rather than
  to any templating in the package key. The `packages:` section is now parsed by
  `PackagesConfigService`; `publish_repositories` and `github` are not modeled yet.
- `Sample.groovy` (`app/src/main/groovy/org/example/Sample.groovy`, no subpackage) is scratch/WIP code
  referencing a `NodeJarResource` class that does not exist anywhere in the codebase. It compiles
  (Groovy resolves unknown symbols lazily) but would throw at runtime if invoked — treat it as
  non-functional, not part of the working pipeline.

## Logging

`org.example.logging.Logger` is a minimal, dependency-free stdout/stderr logger — no SLF4J/Log4j, per
an explicit decision to keep this small. It's a static utility (`Logger.info(msg)`, `Logger.error(msg)`,
`Logger.configureSilent(boolean)`, `Logger.configureTimestamps(boolean)`) rather than an injected
collaborator, specifically so that deeply nested call sites — including the anonymous
`RepositoryListener`/`TransferListener` inner classes in `MavenPublishingService`, which are built by
`protected static` factory methods with no instance to inject into — can log without threading a
`Logger` instance through every constructor.

- `Logger.info` is suppressed when silenced; `Logger.error` always writes to stderr regardless of the
  silent flag — `--silent` only quiets non-error output, per the CLI contract.
- `Logger.configureTimestamps(true)` prefixes every line (info and error alike) with the current
  `Instant.now()` (ISO-8601, UTC), one timestamp per `println` call — so on a multi-line log burst
  each line gets its own timestamp, not one shared for the batch.
- **`TaggedLogger`** (`Logger.withTag(String tag)`) wraps a tag in `[brackets]` between the timestamp
  and the message: `<timestamp> [tag] message`. It's a thin wrapper — `TaggedLogger.info`/`.error`
  just prepend `"[${tag}] "` to the message and delegate to the static `Logger`, so it inherits
  silent/timestamp behavior automatically rather than duplicating it. Every package-processing log
  line is tagged, created fresh per package/variant rather than cached: `PackageResolutionService`
  tags with `group:artifactId` (one tag per config entry, shared across that package's
  versions/variants, since resolution-level messages aren't variant-specific until a classifier is
  picked); `PackagingService` and `MavenPublishingService` (via a `tag` parameter threaded into
  `repositoryListener`/`transferListener`) tag with `group:artifactId:classifier` since each
  `packageAndPublish()`/`publish()` call handles exactly one resolved variant.

Both `silent` and `timestamps` are process-wide static state on `Logger`. Tests that flip either via
`configureSilent(true)`/`configureTimestamps(true)` must reset them in a `cleanup:` block (see
`LoggerTest`, `TaggedLoggerTest`, and `AppTest`'s `--silent`/`--timestamp` tests) — forgetting to would
leak the setting into whichever spec runs next in the same JVM.

## Consumer tests (`org.example.consumer`)

`MavenConsumerTest` and `GradleConsumerTest` prove, end to end, that an artifact this tool publishes
is actually consumable by a real downstream build — via an explicit classifier in the dependency
notation, and via the real OS-detection plugin each ecosystem uses for this exact use case
(`kr.motd.maven:os-maven-plugin` for Maven, `com.google.osdetector` for Gradle). Unlike the rest of the
suite, these are genuinely real integration tests, not hermetic/offline ones:

- **They need network access** — Maven Central (to download the Maven distribution the first time,
  and `os-maven-plugin`/`maven-dependency-plugin`/`maven-help-plugin`) and the Gradle Plugin Portal
  (`com.google.osdetector`). They run as part of the normal `./gradlew test`/`build`, so those tasks
  now require network the first time (subsequent runs are fast — see caching below).
- **`MavenDistribution`** (test support, `app/src/test/groovy/org/example/consumer/`) downloads a real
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
  the explicit-classifier scenario) via `PackagingService` — the same production code path everything
  else in this project uses, into a `@TempDir`-sandboxed local repo, never touching a real `~/.m2` or
  the project's own `testprojects/`/`downloads/`.
- Both real builds are driven by copying the resolved dependency to a known directory
  (`dependency:copy-dependencies` for Maven, a `Copy` task from `configurations.compileClasspath` for
  Gradle) and asserting the expected classifier-suffixed jar filename exists there — proof the actual
  build tool resolved the actual artifact, not just that some API call didn't throw.
- A Groovy pitfall worth knowing if you touch these: `ProcessBuilder` needs a real `List<String>`, and
  a GString from string interpolation (e.g. `"-Dmaven.repo.local=${x}"`) is not a `java.lang.String` —
  passing one in throws `ArrayStoreException` deep inside `ProcessBuilder.start()`. `MavenConsumerTest`
  guards against this with `.collect { it.toString() }` before constructing the command list.
