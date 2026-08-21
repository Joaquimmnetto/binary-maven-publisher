# Binary Maven Publisher

A tool that wraps an arbitrary binary — a native CLI tool, a Node.js/Python/.NET/Ruby distribution,
anything that's just a downloadable file or archive — into a synthetic Maven artifact and publishes
it to a local (`~/.m2`) or remote Maven repository.

Once published, a non-JVM binary can be depended on like any normal Maven artifact, resolved
through the exact same dependency mechanism your build already uses — including per-OS/arch
variants via a real Maven classifier, so a build can pull down "the right binary for this platform"
the same way `os-maven-plugin` (Maven) or `com.google.osdetector` (Gradle) already let you express
that dependency. For each version the tool also installs an aggregator POM (OS-activated Maven
profiles) and a Gradle Module Metadata (`.module`) file alongside the classified jars, so Gradle can
resolve the right platform jar without an explicit classifier and Maven can inherit the platform
choice via a parent POM. The published jar contains no real logic beyond an installer: the bundled
resource itself, plus a small generated Java class that extracts it to disk when a consumer resolves
it.

## Requirements

- JDK 17+
- Network access (to download binaries and, optionally, to reach the GitHub API and a remote Maven
  registry)

No local Maven installation is required — publishing is done directly through the Maven Resolver
(Aether) libraries and the JDK's own compiler/jar tools.

## Quick start

```bash
./gradlew run --args="--yaml packages.yaml --local-maven /tmp/my-local-repo"
```

`packages.yaml` (checked into this repo) is a real, ready-to-run example config covering Node.js,
Python, Ruby, .NET, and a GitHub-releases-backed tool — every URL in it actually resolves. Point
`--local-maven` at a scratch directory the first time you try this out so you don't touch your real
`~/.m2/repository`.

Once it finishes, resolve one of the published artifacts from another project like any other Maven
dependency. In Gradle you can pin a platform explicitly or rely on the published `.module` metadata
(with native OS/arch attributes on the configuration):

```groovy
dependencies {
    // explicit classifier
    implementation "com.joaquimmnetto.binaries:nodejs:24.18.1:linux-x64"
    // or classifier-free (Gradle picks the host platform variant from .module)
    implementation "com.joaquimmnetto.binaries:nodejs:24.18.1"
}
```

## Configuring what to publish

A packages file is a YAML document with a top-level `packages:` map. Each key is a `group:artifactId`
coordinate; each value declares the versions to publish and the OS/arch variants each version is
built for:

```yaml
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
```

Every variant is published under the *same* `artifactId`, distinguished only by its Maven
classifier (`<os>-<arch>` or `<os>-<arch>-<release>`) — this is what lets a consumer resolve
"the nodejs build for my platform" via a real classifier instead of a fake, per-platform artifactId.
`%VERSION%`/`%OS%`/`%ARCH%`/`%RELEASE%` placeholders are substituted per variant/version.

A variant's binary comes from exactly one of three sources:

- **`url:`** — downloaded over HTTP(S). If it's a `.tar.gz`/`.tgz`/`.tar.xz`/`.txz`/`.7z` archive,
  it's automatically extracted and re-packed as a zip before publishing (nothing to configure).
- **`path:`** — a file already on disk, used as-is (no download).
- **`github_release:`** — a named asset on a GitHub release, in `<tag-template>/<asset-name>` form,
  e.g. `v%VERSION%/mytool-x86_64-unknown-linux-musl`. Combine with a package-level `github:
  owner/repo`.

A package with a `github:` repo can also auto-discover its own version list instead of declaring
one explicitly:

```yaml
packages:
  com.example.binaries:mytool:
    github: owner/mytool
    versions:
      from_github: true # every non-draft, non-prerelease release tag
    variant_binaries:
      - os: linux
        arch: x64
        github_release: v%VERSION%/mytool-x86_64-unknown-linux-musl
```

GitHub API access — needed for `github_release:`/`from_github: true`, and to raise the
unauthenticated rate limit — is configured once at the top of the file:

```yaml
github:
  token: # falls back to the GITHUB_TOKEN, then GH_TOKEN, environment variable if left blank
```

See `sample_files.yaml` for an annotated, illustrative reference of every option, and
`packages.yaml` for a real config you can run as-is.

## Command-line options

```
./gradlew run --args="--yaml <packages-file> [--local-maven <path>] [--cache-dir <path>] [--silent] [--timestamp] [--verbose]"
```

| Flag | Required | Description |
|---|---|---|
| `--yaml <file>` | yes | The packages config to read. |
| `--local-maven <path>` | no | Install into this local repository instead of the real `~/.m2/repository`. |
| `--cache-dir <path>` | no | Where downloaded binaries are cached across runs (default: `downloads/`). A binary already present here is reused instead of re-downloaded. |
| `--silent` | no | Suppress all non-error output. |
| `--timestamp` | no | Prefix every log line with an ISO-8601 timestamp. |
| `--verbose` | no | Log every major operation in each pipeline stage, not just successes/failures. |

Flags may appear in any order. Without `--local-maven`, packages install into your **real**
`~/.m2/repository` — pass it explicitly (even to a throwaway directory) while trying this out.

## Architecture

The tool is a small, explicit pipeline. Each package/version/variant runs fetch through classified-jar
publish in parallel; once every variant for a version has finished, a final step installs that
version's aggregator POM and Gradle `.module` metadata:

```
read config → resolve GitHub versions → expand into work items
  → (parallel per variant) fetch → normalize → scaffold → compile & jar → publish classified jar
  → (per version) generate aggregator POM + .module → publish version metadata
```

Work items are processed in parallel. Source is organized by what each part of that pipeline needs:

- **`cli`** — argument parsing and delegation (`Main`), plus `RepublishVersionMetadata` to rebuild
  POM/`.module` for a version whose classified jars are already in a local repo.
- **`domain`** — plain data objects with no I/O: the config model (`PackagesConfig`,
  `PackageDefinition`, `VariantBinary`) and the shape passed between pipeline stages (`WorkItem`,
  `ResolvedPackageBinary`, `WrapperMavenProject`, `BuiltJar`, `PublishedClassifierJar`,
  `VersionMetadata`, `PlatformPublication`).
- **`pipeline`** — everything that does actual work, as one class per stage (`ReadPackagesConfig`,
  `ResolveGithubVersions`, `ExpandPackageVariants`, `FetchVariantBinary`, `NormalizeArchive`,
  `CreateWrapperProject`, `CompileAndJarProject`, `PublishArtifact`, `FinalizeVersionPublication`
  with `GenerateAggregatorPom` / `GenerateGradleModuleMetadata`), orchestrated by
  `PackagesPipeline`. Publishing goes straight through the Maven Resolver (Aether) libraries and the
  JDK's own compiler/jar tools — no Maven installation is ever invoked.
- **`logging`** — a minimal, dependency-free logger (`Logger`) used throughout.

See `CLAUDE.md` for a much more detailed breakdown of each stage, the design decisions behind them,
and known limitations.

## Development

- Build: `./gradlew build`
- Run all tests: `./gradlew test`
- Run a single test class: `./gradlew test --tests "com.github.joaquimmnetto.binarypublisher.cli.AppTest"`
- Rebuild aggregator POM + `.module` for an already-published version (classified jars must exist):
  `./gradlew republishVersionMetadata --args="<local-repo> <groupId> <artifactId> <version> <classifier> [more classifiers...]"`

`CLAUDE.md` has full contributor-facing documentation, including the rationale behind the pipeline
design and every stage's behavior.
