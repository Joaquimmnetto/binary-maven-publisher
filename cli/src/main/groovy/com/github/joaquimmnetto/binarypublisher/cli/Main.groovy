package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.logging.Logger

import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey

class Main {

    private static final String SILENT_FLAG = "--silent"
    private static final String TIMESTAMP_FLAG = "--timestamp"
    private static final String VERBOSE_FLAG = "--verbose"
    private static final String DAEMON_FLAG = "--daemon-mode"
    private static final List<String> BOOLEAN_FLAGS = [SILENT_FLAG, TIMESTAMP_FLAG, VERBOSE_FLAG, DAEMON_FLAG]
    private static final List<String> VALUE_FLAGS = ["--yaml", "--local-maven", "--cache-dir"]

    static void main(String[] args) {
        int exitCode = run(args)
        if (exitCode != 0) {
            System.exit(exitCode)
        }
    }

    static int run(String[] args) {
        Map<String, String> options
        try {
            options = parseOptions(args)
        } catch (IllegalArgumentException e) {
            Logger.console().error(e.message)
            return 1
        }

        Logger logger = Logger.console(
                options.containsKey(SILENT_FLAG),
                options.containsKey(TIMESTAMP_FLAG),
                options.containsKey(VERBOSE_FLAG)
        )

        def yamlArg = options["--yaml"]
        if (!yamlArg) {
            logger.error "Usage: Main --yaml <packages-file> [--local-maven <local-maven-repo-path>] [--cache-dir <path>] [$SILENT_FLAG] [$TIMESTAMP_FLAG] [$VERBOSE_FLAG] [$DAEMON_FLAG]"
            return 1
        }

        def yamlFile = Path.of(yamlArg)
        if (!Files.exists(yamlFile)) {
            logger.error "Error: YAML file not found at ${yamlFile}"
            return 1
        }

        def localMavenArg = options["--local-maven"]
        def localRepoOverride = localMavenArg ? Path.of(localMavenArg) : null

        def cacheDirArg = options["--cache-dir"]
        def cacheDir = cacheDirArg ? Path.of(cacheDirArg) : Paths.get("downloads")

        def isDaemonMode = options.containsKey(DAEMON_FLAG)

        def lastConfig = PackagesConfigFactory.read(yamlFile, logger)
        def toPublish = lastConfig
        while (true) {
            def runner = new CliPublishRunner(Paths.get("testprojects"), cacheDir, localRepoOverride, logger)
            def result = runner.publishAll(toPublish)
            if (result.hasErrors()) {
                logger.error("Some packages have failed")
                result.errors().forEach {
                    logger.withTag(it.packageName).error(it.message)
                }
            }
            if (!isDaemonMode) {
                return result.isSuccess() ? 0 : 1
            } else {
                logger.info("Waiting for changes in $yamlFile...")
                def newConfig = watchForNewConfig(yamlFile, logger)
                toPublish = newConfig.diff(lastConfig)
                lastConfig = newConfig
            }
        }
    }

    /** Blocks until {@code yamlFile} changes and re-parses to a valid {@link PackagesConfig}. */
    static PackagesConfig watchForNewConfig(Path yamlFile, Logger logger = null) {
        def log = logger ?: new Logger()
        Path dir = yamlFile.toAbsolutePath().parent
        Path fileName = yamlFile.toAbsolutePath().fileName
        def watcher = FileSystems.default.newWatchService()
        return watcher.withCloseable { watchService ->
            dir.register(watchService, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE)
            while (true) {
                WatchKey key = watchService.take()
                def changed = key.pollEvents().any { it.context() == fileName }
                key.reset()
                if (!changed) {
                    continue
                }
                Thread.sleep(5000)

                try {
                    return PackagesConfigFactory.read(yamlFile, log)
                } catch (Exception e) {
                    log.verbose "Failed to parse ${yamlFile} after change: ${e.class.simpleName}: ${e.message}"
                }
            }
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
                throw new IllegalArgumentException("Error: unknown option ${flag}")
            }
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Error: missing value for option ${flag}")
            }
            options[flag] = args[i + 1]
            i += 2
        }
        return options
    }
}
