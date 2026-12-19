package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.PackageDefinition
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.domain.PackagingSpec
import com.github.joaquimmnetto.binarypublisher.domain.VariantBinary
import com.github.joaquimmnetto.binarypublisher.domain.VariantRemoteSource
import com.github.joaquimmnetto.binarypublisher.domain.VersionConstraint
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import org.yaml.snakeyaml.Yaml

import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the `packages:` (and top-level `github:`) sections of a declarative YAML config file
 * into a {@link PackagesConfig}. Owned by the CLI front end so {@code :core} stays free of YAML
 * parsing dependencies.
 */
class PackagesConfigFactory {

    static PackagesConfig read(Path yamlFile, Logger logger = null) {
        def log = logger ?: new Logger()
        log.verbose "Reading packages config from ${yamlFile}"
        Map root = Files.newInputStream(yamlFile).withCloseable { new Yaml().load(it) } as Map
        Map packagesNode = (root?.packages ?: [:]) as Map
        List<PackageDefinition> packages = packagesNode.collect { key, value -> parsePackage(key as String, value as Map) }
        String githubToken = resolveGithubToken(root?.github as Map)
        log.verbose "Parsed ${packages.size()} package definition(s); GitHub token: ${githubToken ? 'configured' : 'none'}"

        return new PackagesConfig(packages, githubToken)
    }

    private static PackageDefinition parsePackage(String key, Map node) {
        def parts = key.split(":", 2)
        def versionsNode = node?.versions
        boolean versionsFromGithub = versionsNode instanceof Map && versionsNode.from_github
        List<String> versions = versionsFromGithub ? [] : parseVersions(versionsNode)

        List<Map> rawVariants = (node?.variant_binaries ?: []) as List<Map>
        List<VariantBinary> variants = rawVariants.collect { parseVariant(it) }

        VersionConstraint versionConstraint =
                versionsFromGithub && versionsNode instanceof Map && versionsNode.constraint ?
                        VersionConstraint.parse(versionsNode.constraint as String) :
                        null

        PackagingSpec packaging = node?.packaging ? PackagingSpec.parse(node.packaging as Map) : null
        boolean universalVariant = node?.universal_variant == null ? true : node.universal_variant as Boolean
        return new PackageDefinition(parts[0], parts[1], versions, variants, node?.github as String, versionsFromGithub,
                versionConstraint, packaging, universalVariant)
    }

    private static List<String> parseVersions(Object versionsNode) {
        return versionsNode instanceof List ? versionsNode.collect { it.toString() } : []
    }

    private static VariantBinary parseVariant(Map node) {
        PackagingSpec packaging = node.packaging ? PackagingSpec.parse(node.packaging as Map) : null
        List<VariantRemoteSource> remoteSources = parseRemoteSources(node)
        return new VariantBinary(node.os as String, node.arch as String, node.release as String,
                node.path as String, remoteSources, packaging)
    }

    private static List<VariantRemoteSource> parseRemoteSources(Map node) {
        if (node.sources instanceof List) {
            return (node.sources as List).collect { parseRemoteSourceEntry(it as Map) }
        }
        def githubNode = node.github_release
        def urlNode = node.url
        boolean githubIsList = githubNode instanceof List
        boolean urlIsList = urlNode instanceof List
        if (githubNode != null && urlNode != null && !githubIsList && !urlIsList) {
            return [VariantRemoteSource.githubRelease(githubNode as String)]
        }
        List<VariantRemoteSource> sources = []
        if (githubIsList) {
            (githubNode as List).each { sources.add(VariantRemoteSource.githubRelease(it as String)) }
        } else if (githubNode != null) {
            sources.add(VariantRemoteSource.githubRelease(githubNode as String))
        }
        if (urlIsList) {
            (urlNode as List).each { sources.add(VariantRemoteSource.url(it as String)) }
        } else if (urlNode != null) {
            sources.add(VariantRemoteSource.url(urlNode as String))
        }
        return sources
    }

    private static VariantRemoteSource parseRemoteSourceEntry(Map entry) {
        boolean hasUrl = entry.url != null
        boolean hasGithub = entry.github_release != null
        if (hasUrl == hasGithub) {
            throw new IllegalArgumentException(
                    "each sources entry must declare exactly one of url or github_release, got: ${entry.keySet()}")
        }
        return hasUrl ? VariantRemoteSource.url(entry.url as String)
                : VariantRemoteSource.githubRelease(entry.github_release as String)
    }

    /** Falls back to GITHUB_TOKEN, then GH_TOKEN, if the YAML doesn't declare one. */
    private static String resolveGithubToken(Map githubNode) {
        return (githubNode?.token as String) ?: System.getenv("GITHUB_TOKEN") ?: System.getenv("GH_TOKEN")
    }
}
