package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar;
import com.github.joaquimmnetto.binarypublisher.domain.WrapperMavenProject;
import com.github.joaquimmnetto.binarypublisher.logging.Logger;
import com.github.joaquimmnetto.binarypublisher.logging.TaggedLogger;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

/**
 * Compiles a {@link WrapperMavenProject} using only the JDK's own compiler and jar writer.
 */
public class CompileAndJarProject {

    protected static final String JAVA_RELEASE = "17";
    protected static final LocalDateTime JAR_ENTRY_TIME = LocalDateTime.of(1980, 2, 1, 0, 0);

    private final Logger logger;

    public CompileAndJarProject() {
        this(null);
    }

    public CompileAndJarProject(Logger logger) {
        this.logger = logger != null ? logger : new Logger();
    }

    public BuiltJar compile(WrapperMavenProject project) throws IOException {
        Path target = project.getMvnTargetDir();
        TaggedLogger log = logger.withTag(project.getFullIdentifier());

        if (CreateWrapperProject.deleteRecursively(target)) {
            log.info("Deleted previous existing " + target + " directory");
        }
        Files.createDirectories(project.getCompiledClassesDir());

        compileSources(project.getJavaSourceRoot(), project.getCompiledClassesDir(), log);
        copyResources(project.getResourcesRoot(), project.getCompiledClassesDir());

        Path jar = target.resolve(project.stagingName() + ".jar");
        writeJar(project.getCompiledClassesDir(), jar, log);
        return BuiltJar.from(project, jar);
    }

    protected static void compileSources(Path sourceDir, Path classesDir, TaggedLogger log) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("no java compiler available — run this tool on a JDK, not a JRE");
        }
        if (!Files.isDirectory(sourceDir)) {
            throw new IllegalArgumentException("could not find " + sourceDir + " — generate the project first");
        }

        List<File> sources;
        try (Stream<Path> paths = Files.walk(sourceDir)) {
            sources = paths
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .map(Path::toFile)
                    .toList();
        }
        if (sources.isEmpty()) {
            throw new IllegalStateException("no java sources found under " + sourceDir);
        }
        log.verbose("Compiling " + sources.size() + " java source file(s) from " + sourceDir);

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(
                diagnostics, Locale.getDefault(), Charset.defaultCharset())) {
            fm.setLocation(StandardLocation.CLASS_OUTPUT, List.of(classesDir.toFile()));
            JavaCompiler.CompilationTask compileTask = compiler.getTask(
                    null, fm, diagnostics,
                    List.of("--release", JAVA_RELEASE), null,
                    fm.getJavaFileObjectsFromFiles(sources));
            Boolean success = compileTask.call();
            if (!Boolean.TRUE.equals(success)) {
                StringBuilder errors = new StringBuilder("could not compile the generated project:\n");
                for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
                    if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                        errors.append("  ").append(diagnostic).append('\n');
                    }
                }
                throw new IllegalStateException(errors.toString());
            }
        }
    }

    protected static void copyResources(Path resourceDir, Path classesDir) throws IOException {
        if (!Files.isDirectory(resourceDir)) {
            return;
        }
        List<Path> files;
        try (Stream<Path> paths = Files.walk(resourceDir)) {
            files = paths.filter(Files::isRegularFile).toList();
        }
        for (Path source : files) {
            Path destination = classesDir.resolve(resourceDir.relativize(source));
            Files.createDirectories(destination.getParent());
            Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    protected static void writeJar(Path classesDir, Path jar, TaggedLogger log) throws IOException {
        log.verbose("Writing jar to " + jar);
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");

        List<Path> contents;
        try (Stream<Path> paths = Files.walk(classesDir)) {
            contents = paths.filter(p -> !p.equals(classesDir)).sorted().toList();
        }

        Files.createDirectories(jar.getParent());
        try (JarOutputStream jarOut = new JarOutputStream(Files.newOutputStream(jar), manifest)) {
            for (Path path : contents) {
                boolean isDirectory = Files.isDirectory(path);
                String name = classesDir.relativize(path).toString().replace(File.separator, "/");
                JarEntry entry = new JarEntry(isDirectory ? name + "/" : name);
                entry.setTimeLocal(JAR_ENTRY_TIME);
                jarOut.putNextEntry(entry);
                if (!isDirectory) {
                    Files.copy(path, jarOut);
                }
                jarOut.closeEntry();
            }
        }
    }
}
