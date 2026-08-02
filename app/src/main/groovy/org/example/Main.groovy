package org.example

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

class Main {
    static void main(String[] args) {
        if (args.length < 3) {
            println "Usage: groovy Main.groovy <path-to-binary> <full-package-name> <package-version> [local-maven-repo-path]"
            System.exit(1)
        }

        Path binaryPath = Path.of(args[0])
        if (!Files.exists(binaryPath)) {
            println "Error: Binary file not found at -> ${binaryPath}"
            System.exit(1)
        }
        String fullName = args[1]
        def parts = fullName.split("\\.")
        String artifactName = parts[-1]
        String artifactGroup = parts[0..-1].join(".")
        String artifactVersion = args[2]
        Path localRepoOverride = args.length >= 4 ? Path.of(args[3]) : null

        new PackageCommand(Paths.get("testprojects"), localRepoOverride)
                .execute(binaryPath, artifactGroup, artifactName, artifactVersion)
    }
}
