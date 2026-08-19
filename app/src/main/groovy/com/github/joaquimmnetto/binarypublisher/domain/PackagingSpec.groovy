package com.github.joaquimmnetto.binarypublisher.domain

import groovy.transform.EqualsAndHashCode

/**
 * Controls what ends up in the resource bundled into the generated jar, for one package or one of
 * its variants — see {@code SelectPackagedFiles}. May be declared at the package root (applying to
 * every variant that doesn't declare its own) or on an individual {@code variant_binaries} entry
 * (applying only to that variant, entirely replacing the package-root block rather than merging
 * with it — see {@code ExpandPackageVariants}). {@code singleBinaryPattern} is mutually exclusive
 * with {@code includePatterns}/{@code excludePatterns} — validated here, at parse time, since each
 * block is self-contained and never merged field-by-field with another.
 *
 * All patterns are regexes, matched with full-string ({@code Pattern.matches}) semantics against an
 * archive/directory entry's original path — {@code ignoreBaseDir} only changes what a surviving
 * entry is renamed to in the output, never what the patterns are matched against.
 */
@EqualsAndHashCode
class PackagingSpec {

    final String singleBinaryPattern
    final boolean ignoreBaseDir
    final List<String> includePatterns
    final List<String> excludePatterns

    PackagingSpec(String singleBinaryPattern = null, boolean ignoreBaseDir = false,
                  List<String> includePatterns = [], List<String> excludePatterns = []) {
        this.singleBinaryPattern = singleBinaryPattern
        this.ignoreBaseDir = ignoreBaseDir
        this.includePatterns = includePatterns
        this.excludePatterns = excludePatterns
    }

    static PackagingSpec parse(Map node) {
        String singleBinaryPattern = node.single_binary_pattern as String
        boolean ignoreBaseDir = (node.ignore_base_dir as Boolean) ?: false
        List<String> includePatterns = parsePatternList(node.include_pattern)
        List<String> excludePatterns = parsePatternList(node.exclude_pattern)

        if (singleBinaryPattern && (includePatterns || excludePatterns)) {
            throw new IllegalArgumentException(
                    "packaging config declares both single_binary_pattern and include_pattern/exclude_pattern " +
                            "— these are mutually exclusive")
        }
        new PackagingSpec(singleBinaryPattern, ignoreBaseDir, includePatterns, excludePatterns)
    }

    private static List<String> parsePatternList(Object node) {
        node instanceof List ? node.collect { it.toString() } : []
    }
}
