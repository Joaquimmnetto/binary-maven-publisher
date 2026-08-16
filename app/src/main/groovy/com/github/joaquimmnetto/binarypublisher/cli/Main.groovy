package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.pipeline.PackagesPipeline
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfigFactory

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class Main {

    private static final String SILENT_FLAG = "--silent"
    private static final String TIMESTAMP_FLAG = "--timestamp"
    private static final String VERBOSE_FLAG = "--verbose"
    private static final String DAEMON_FLAG = "--daemon"
    private static final List<String> BOOLEAN_FLAGS = [SILENT_FLAG, TIMESTAMP_FLAG, VERBOSE_FLAG]
    private static final List<String> VALUE_FLAGS = ["--yaml", "--local-maven", "--cache-dir"]

    static void main(String[] args) {
        Map<String, String> options = parseOptions(args)
        Logger.configureSilent(options.containsKey(SILENT_FLAG))
        Logger.configureTimestamps(options.containsKey(TIMESTAMP_FLAG))
        Logger.configureVerbose(options.containsKey(VERBOSE_FLAG))

        String yamlArg = options["--yaml"]
        if (!yamlArg) {
            Logger.error "Usage: groovy Main.groovy --yaml <packages-file> [--local-maven <local-maven-repo-path>] [--cache-dir <path>] [--silent] [--timestamp] [--verbose]"
            System.exit(1)
        }

        Path yamlFile = Path.of(yamlArg)
        if (!Files.exists(yamlFile)) {
            Logger.error "Error: YAML file not found at -> ${yamlFile}"
            System.exit(1)
        }

        String localMavenArg = options["--local-maven"]
        Path localRepoOverride = localMavenArg ? Path.of(localMavenArg) : null

        String cacheDirArg = options["--cache-dir"]
        Path cacheDir = cacheDirArg ? Path.of(cacheDirArg) : Paths.get("downloads")

        def config = PackagesConfigFactory.read(yamlFile)
        def pipeline = new PackagesPipeline(Paths.get("testprojects"), cacheDir, localRepoOverride)

        def errors = pipeline.publishAll(config)
        if(errors.size() > 0) {
            Logger.error("Some packages have failed")
            errors.forEach {
                Logger.withTag(it.packageName).error(it.message)
            }
            System.exit(1)
        }
    }

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = [:]
        int i = 0
        while (i < args.length) {
            String flag = args[i]
            if (flag in BOOLEAN_FLAGS) {
                options[flag] = "true"
                i += 1
                continue
            }
            if (!(flag in VALUE_FLAGS)) {
                Logger.error "Error: unknown option ${flag}"
                System.exit(1)
            }
            if (i + 1 >= args.length) {
                Logger.error "Error: missing value for option ${flag}"
                System.exit(1)
            }
            options[flag] = args[i + 1]
            i += 2
        }
        return options
    }
}
