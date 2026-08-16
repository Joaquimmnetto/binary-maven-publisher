package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar
import com.github.joaquimmnetto.binarypublisher.domain.WrapperMavenProject
import com.github.joaquimmnetto.binarypublisher.logging.Logger
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger

import javax.tools.Diagnostic
import javax.tools.DiagnosticCollector
import javax.tools.JavaFileObject
import javax.tools.StandardLocation
import javax.tools.ToolProvider
import java.nio.charset.Charset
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
 * Compiles a {@link WrapperMavenProject} using only the JDK's own compiler and jar writer, so the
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
     * already embeds the version — see {@link com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary#stagingName}),
     * the same path 'mvn package' would produce.
     */
    BuiltJar compile(WrapperMavenProject project) {
        def target = project.mvnTargetDir
        def logger = Logger.withTag(project.fullIdentifier)

        // remove old build information to ensure clean build
        if(project.mvnTargetDir.deleteDir()) {
            logger.info("Deleted previous existing $target directory")
        }
        Files.createDirectories(project.compiledClassesDir)

        compileSources(project.javaSourceRoot, project.compiledClassesDir, logger)
        copyResources(project.resourcesRoot, project.compiledClassesDir)


        def jar = target.resolve("${project.stagingName}.jar")
        writeJar(project.compiledClassesDir, jar, logger)
        return BuiltJar.from(project, jar)
    }

    protected static void compileSources(Path sourceDir, Path classesDir, TaggedLogger logger) {
        def compiler = ToolProvider.systemJavaCompiler
        if (compiler == null) {
            throw new IllegalStateException("no java compiler available — run this tool on a JDK, not a JRE")
        }
        if (!Files.isDirectory(sourceDir)) {
            throw new IllegalArgumentException("could not find $sourceDir — generate the project first")
        }

        List<File> sources = []
        Files.walk(sourceDir).withCloseable { Stream<Path> paths ->
            paths.filter { it.fileName.toString().endsWith(".java") }
                    .sorted()
                    .forEach { sources.add(it.toFile()) }
        }
        if (sources.isEmpty()) {
            throw new IllegalStateException("no java sources found under $sourceDir")
        }
        logger.verbose "-> Compiling ${sources.size()} java source file(s) from ${sourceDir}"

        def diagnostics = new DiagnosticCollector<JavaFileObject>()
        def compilerFileManager = compiler.getStandardFileManager(diagnostics, Locale.default, Charset.defaultCharset())
        compilerFileManager.withCloseable { fm ->
            fm.setLocation(StandardLocation.CLASS_OUTPUT, [classesDir.toFile()])
            def compileTask = compiler.getTask(null, fm, diagnostics,
                    ["--release", JAVA_RELEASE], null,
                    fm.getJavaFileObjectsFromFiles(sources))
            def success = compileTask.call()
            if (!success) {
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
                def destination = classesDir.resolve(resourceDir.relativize(source))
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

        List<Path> contents = []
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
}
