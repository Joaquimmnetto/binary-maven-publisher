package org.example.pipeline

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.domain.VariantBinary
import org.example.logging.Logger
import org.yaml.snakeyaml.Yaml

import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the `packages:` (and top-level `github:`) sections of a declarative config file (see
 * sample_files.yaml) into a {@link PackagesConfig}. The first stage of the packages pipeline.
 */
class ReadPackagesConfig {

    PackagesConfig read(Path yamlFile) {
        Logger.verbose "Reading packages config from ${yamlFile}"
        Map root = Files.newInputStream(yamlFile).withCloseable { new Yaml().load(it) } as Map
        Map packagesNode = (root?.packages ?: [:]) as Map
        List<PackageDefinition> packages = packagesNode.collect { key, value -> parsePackage(key as String, value as Map) }
        String githubToken = resolveGithubToken(root?.github as Map)
        Logger.verbose "Parsed ${packages.size()} package definition(s); GitHub token: ${githubToken ? 'configured' : 'none'}"
        new PackagesConfig(packages, githubToken)
    }

    private static PackageDefinition parsePackage(String key, Map node) {
        def parts = key.split(":", 2)
        def versionsNode = node?.versions
        boolean versionsFromGithub = versionsNode instanceof Map && versionsNode.from_github
        List<String> versions = versionsFromGithub ? [] : parseVersions(versionsNode)
        List<VariantBinary> variants = ((node?.variant_binaries ?: []) as List<Map>).collect { parseVariant(it) }
        new PackageDefinition(parts[0], parts[1], versions, variants, node?.github as String, versionsFromGithub)
    }

    private static List<String> parseVersions(Object versionsNode) {
        versionsNode instanceof List ? versionsNode.collect { it.toString() } : []
    }

    private static VariantBinary parseVariant(Map node) {
        new VariantBinary(node.os as String, node.arch as String, node.release as String,
                node.url as String, node.path as String, node.github_release as String)
    }

    /** Falls back to GITHUB_TOKEN, then GH_TOKEN, if the YAML doesn't declare one. */
    private static String resolveGithubToken(Map githubNode) {
        (githubNode?.token as String) ?: System.getenv("GITHUB_TOKEN") ?: System.getenv("GH_TOKEN")
    }
}
