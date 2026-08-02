package org.example.pipeline

import org.example.domain.BuiltJar
import org.example.domain.ScaffoldedProject
import org.example.logging.Logger
import org.example.logging.TaggedLogger

import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.StandardLocation
import javax.tools.ToolProvider

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest
import java.util.stream.Stream

/**
 * Compiles a {@link ScaffoldedProject} using only the JDK's own compiler and jar writer, so the
 * tool never depends on a Maven installation. Layout conventions match Maven's so that
 * {@link PublishArtifact} can publish what is produced here.
 */
class CompileAndJarProject {

    /** Bytecode level of the generated wrapper — matches the JDK this tool is built against. */
    protected static final String JAVA_RELEASE = "17"

    /** Any fixed date above the zip format's 1980 floor; keeps jar entries reproducible. */
    protected static final LocalDateTime JAR_ENTRY_TIME = LocalDateTime.of(1980, 2, 1, 0, 0)

    /**
     * Compiles the scaffolded project and packages it as target/<stagingName>.jar (stagingName
     * already embeds the version — see {@link org.example.domain.ResolvedPackageBinary#stagingName}),
     * the same path 'mvn package' would produce.
     */
    BuiltJar compile(ScaffoldedProject project) {
        Path projectRoot = project.projectDir
        Path target = projectRoot.resolve("target")
        Path classesDir = target.resolve("classes")
        TaggedLogger logger = Logger.withTag("${project.group}:${project.artifactId}:${project.classifier}")

        deleteRecursively(classesDir)
        Files.createDirectories(classesDir)

        compileSources(projectRoot.resolve("src").resolve("main").resolve("java"), classesDir, logger)
        copyResources(projectRoot.resolve("src").resolve("main").resolve("resources"), classesDir)

        // target/ is ours to manage: drop stale jars so an older build cannot be picked up.
        Files.list(target).withCloseable { Stream<Path> entries ->
            entries.filter { it.fileName.toString().endsWith(".jar") }.forEach {
                logger.verbose "-> Removing stale jar ${it}"
                Files.delete(it)
            }
        }

        Path jar = target.resolve("${project.stagingName}.jar")
        writeJar(classesDir, jar, logger)
        BuiltJar.from(project, jar)
    }

    protected static void compileSources(Path sourceDir, Path classesDir, TaggedLogger logger) {
        def compiler = ToolProvider.systemJavaCompiler
        if (compiler == null) {
            throw new IllegalStateException("no java compiler available — run this tool on a JDK, not a JRE")
        }
        if (!Files.isDirectory(sourceDir)) {
            throw new IllegalStateException("could not find $sourceDir — generate the project first")
        }

        def sources = []
        Files.walk(sourceDir).withCloseable { Stream<Path> paths ->
            paths.filter { it.fileName.toString().endsWith(".java") }
                    .sorted()
                    .forEach { sources << it.toFile() }
        }
        if (sources.isEmpty()) {
            throw new IllegalStateException("no java sources found under $sourceDir")
        }
        logger.verbose "-> Compiling ${sources.size()} java source file(s) from ${sourceDir}"

        def diagnostics = new DiagnosticCollector<JavaFileObject>()
        compiler.getStandardFileManager(diagnostics, null, null).withCloseable { fileManager ->
            fileManager.setLocation(StandardLocation.CLASS_OUTPUT, [classesDir.toFile()])
            def task = compiler.getTask(null, fileManager, diagnostics,
                    ["--release", JAVA_RELEASE], null,
                    fileManager.getJavaFileObjectsFromFiles(sources))
            if (!task.call()) {
                def errors = diagnostics.diagnostics.findAll { it.kind == Diagnostic.Kind.ERROR }
                throw new IllegalStateException("could not compile the generated project:\n" +
                        errors.collect { "  $it" }.join("\n"))
            }
        }
    }

    protected static void copyResources(Path resourceDir, Path classesDir) {
        if (!Files.isDirectory(resourceDir)) {
            return
        }
        Files.walk(resourceDir).withCloseable { Stream<Path> paths ->
            paths.filter { Files.isRegularFile(it) }.forEach { Path source ->
                def destination = classesDir.resolve(resourceDir.relativize(source).toString())
                Files.createDirectories(destination.parent)
                Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING)
            }
        }
    }

    protected static void writeJar(Path classesDir, Path jar, TaggedLogger logger) {
        logger.verbose "-> Writing jar to ${jar}"
        def manifest = new Manifest()
        manifest.mainAttributes.put(Attributes.Name.MANIFEST_VERSION, "1.0")
        // No Main-Class: the generated wrapper is a library for its consumer to call, not a CLI.

        def contents = []
        Files.walk(classesDir).withCloseable { Stream<Path> paths ->
            paths.filter { it != classesDir }.sorted().forEach { contents << it }
        }

        Files.createDirectories(jar.parent)
        new JarOutputStream(Files.newOutputStream(jar), manifest).withCloseable { jarOut ->
            contents.each { Path path ->
                def isDirectory = Files.isDirectory(path)
                def name = classesDir.relativize(path).toString().replace(File.separator, "/")
                def entry = new JarEntry(isDirectory ? "$name/" : name)
                // Fixed entry timestamps so rebuilding the same input produces the same jar.
                entry.setTimeLocal(JAR_ENTRY_TIME)
                jarOut.putNextEntry(entry)
                if (!isDirectory) {
                    Files.copy(path, jarOut)
                }
                jarOut.closeEntry()
            }
        }
    }

    protected static void deleteRecursively(Path root) {
        if (!Files.exists(root)) {
            return
        }
        Files.walk(root).withCloseable { Stream<Path> paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
        }
    }
}
