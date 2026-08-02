package org.example.pipeline

import org.example.domain.PackageDefinition
import org.example.domain.PackagesConfig
import org.example.domain.VariantBinary
import org.yaml.snakeyaml.Yaml

import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the `packages:` section of a declarative config file (see sample_files.yaml) into a
 * {@link PackagesConfig}. The first stage of the packages pipeline.
 */
class ReadPackagesConfig {

    PackagesConfig read(Path yamlFile) {
        Map root = Files.newInputStream(yamlFile).withCloseable { new Yaml().load(it) } as Map
        Map packagesNode = (root?.packages ?: [:]) as Map
        List<PackageDefinition> packages = packagesNode.collect { key, value -> parsePackage(key as String, value as Map) }
        new PackagesConfig(packages)
    }

    private static PackageDefinition parsePackage(String key, Map node) {
        def parts = key.split(":", 2)
        List<String> versions = parseVersions(node?.versions)
        List<VariantBinary> variants = ((node?.variant_binaries ?: []) as List<Map>).collect { parseVariant(it) }
        new PackageDefinition(parts[0], parts[1], versions, variants)
    }

    private static List<String> parseVersions(Object versionsNode) {
        // e.g. `versions: { from_github: true }` isn't resolvable from the YAML alone yet.
        versionsNode instanceof List ? versionsNode.collect { it.toString() } : []
    }

    private static VariantBinary parseVariant(Map node) {
        new VariantBinary(node.os as String, node.arch as String, node.release as String,
                node.url as String, node.path as String)
    }
}
