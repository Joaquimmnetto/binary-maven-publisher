package com.github.joaquimmnetto.binarypublisher.cli

import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfig
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.pipeline.PackagesPipeline
import com.github.joaquimmnetto.binarypublisher.domain.PackagesConfigFactory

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
        Map<String, String> options = parseOptions(args)
        Logger.configureSilent(options.containsKey(SILENT_FLAG))
        Logger.configureTimestamps(options.containsKey(TIMESTAMP_FLAG))
        Logger.configureVerbose(options.containsKey(VERBOSE_FLAG))

        def yamlArg = options["--yaml"]
        if (!yamlArg) {
            Logger.error "Usage: groovy Main.groovy --yaml <packages-file> [--local-maven <local-maven-repo-path>] [--cache-dir <path>] [$SILENT_FLAG] [$TIMESTAMP_FLAG] [$VERBOSE_FLAG] [$DAEMON_FLAG]"
            System.exit(1)
        }

        def yamlFile = Path.of(yamlArg)
        if (!Files.exists(yamlFile)) {
            Logger.error "Error: YAML file not found at -> ${yamlFile}"
            System.exit(1)
        }

        def localMavenArg = options["--local-maven"]
        def localRepoOverride = localMavenArg ? Path.of(localMavenArg) : null

        def cacheDirArg = options["--cache-dir"]
        def cacheDir = cacheDirArg ? Path.of(cacheDirArg) : Paths.get("downloads")

        def isDaemonMode = options.containsKey(DAEMON_FLAG)

        def lastConfig = PackagesConfigFactory.read(yamlFile)
        def toPublish = lastConfig
        while(true) {
            def pipeline = new PackagesPipeline(Paths.get("testprojects"), cacheDir, localRepoOverride)
            def errors = pipeline.publishAll(toPublish)
            if(errors.size() > 0) {
                Logger.error("Some packages have failed")
                errors.forEach {
                    Logger.withTag(it.packageName).error(it.message)
                }
            }
            if(!isDaemonMode) {
                System.exit(errors.size() > 0? 1 : 0)
            } else {
                Logger.info("Waiting for changes in $yamlFile...")
                def newConfig = watchForNewConfig(yamlFile) //blocks
                toPublish = newConfig.diff(lastConfig)
                lastConfig = newConfig
            }
        }
    }

    /** Blocks until {@code yamlFile} changes and re-parses to a valid {@link PackagesConfig}. */
    static PackagesConfig watchForNewConfig(Path yamlFile) {
        Path dir = yamlFile.toAbsolutePath().parent
        Path fileName = yamlFile.toAbsolutePath().fileName
        def watcher = FileSystems.default.newWatchService()
        return watcher.withCloseable { watchService ->
            dir.register(watchService, StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_CREATE)
            while (true) {
                WatchKey key = watchService.take() //blocks until an event
                def changed = key.pollEvents().any { it.context() == fileName }
                key.reset()
                if (!changed) {
                    continue
                }
                Thread.sleep(5000) // let a mid-write save finish before reading it back

                try {
                    return PackagesConfigFactory.read(yamlFile)
                } catch (Exception e) {
                    Logger.verbose "Failed to parse ${yamlFile} after change: ${e.class.simpleName}: ${e.message}"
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
