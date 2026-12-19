package com.github.joaquimmnetto.binarypublisher.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Controls what ends up in the resource bundled into the generated jar, for one package or one of
 * its variants.
 */
public record PackagingSpec(
        String singleBinaryPattern,
        boolean ignoreBaseDir,
        List<String> includePatterns,
        List<String> excludePatterns
) {

    public PackagingSpec {
        includePatterns = includePatterns == null ? List.of() : List.copyOf(includePatterns);
        excludePatterns = excludePatterns == null ? List.of() : List.copyOf(excludePatterns);
    }

    public PackagingSpec() {
        this(null, false, List.of(), List.of());
    }

    public PackagingSpec(String singleBinaryPattern) {
        this(singleBinaryPattern, false, List.of(), List.of());
    }

    public PackagingSpec(String singleBinaryPattern, boolean ignoreBaseDir) {
        this(singleBinaryPattern, ignoreBaseDir, List.of(), List.of());
    }

    public PackagingSpec(String singleBinaryPattern, boolean ignoreBaseDir, List<String> includePatterns) {
        this(singleBinaryPattern, ignoreBaseDir, includePatterns, List.of());
    }

    public static PackagingSpec parse(Map<?, ?> node) {
        Object singleNode = node.get("single_binary_pattern");
        String singleBinaryPattern = singleNode == null ? null : singleNode.toString();
        Object ignoreNode = node.get("ignore_base_dir");
        boolean ignoreBaseDir = ignoreNode instanceof Boolean b && b;
        List<String> includePatterns = parsePatternList(node.get("include_pattern"));
        List<String> excludePatterns = parsePatternList(node.get("exclude_pattern"));

        if (singleBinaryPattern != null && !singleBinaryPattern.isEmpty()
                && (!includePatterns.isEmpty() || !excludePatterns.isEmpty())) {
            throw new IllegalArgumentException(
                    "packaging config declares both single_binary_pattern and include_pattern/exclude_pattern "
                            + "— these are mutually exclusive");
        }
        return new PackagingSpec(singleBinaryPattern, ignoreBaseDir, includePatterns, excludePatterns);
    }

    private static List<String> parsePatternList(Object node) {
        if (!(node instanceof List<?> list)) {
            return List.of();
        }
        List<String> result = new ArrayList<>(list.size());
        for (Object item : list) {
            result.add(item.toString());
        }
        return List.copyOf(result);
    }
}
