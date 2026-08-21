package com.github.joaquimmnetto.binarypublisher.pipeline

import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription
import com.github.joaquimmnetto.binarypublisher.domain.ResolvedPackageBinary
import spock.lang.Specification
import spock.lang.TempDir

import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Compiles a real universal-variant wrapper jar and runs its generated installer class, to prove
 * the ported OS/arch detection in {@code UniversalWrapperMain.java} actually picks the bundled
 * resource matching the host platform at runtime — not just that the template substitutes cleanly.
 */
class UniversalVariantInstallerTest extends Specification {

    @TempDir
    Path stagingDir

    @TempDir
    Path sourceDir

    @TempDir
    Path installDir

    private String originalOsName
    private String originalOsArch

    def setup() {
        originalOsName = System.getProperty("os.name")
        originalOsArch = System.getProperty("os.arch")
    }

    def cleanup() {
        System.setProperty("os.name", originalOsName)
        System.setProperty("os.arch", originalOsArch)
    }

    private Class<?> compileAndLoadInstaller() {
        def linuxBinary = Files.write(sourceDir.resolve("mytool-linux"), "linux-content".bytes)
        def windowsBinary = Files.write(sourceDir.resolve("mytool-windows"), "windows-content".bytes)
        def pack = new PackageDescription("com.example", "mytool", "1.0.0", PackageDescription.UNIVERSAL_CLASSIFIER)
        def resourcesByClassifier = [
                "linux-x86_64"  : new ResolvedPackageBinary(linuxBinary),
                "windows-x86_64": new ResolvedPackageBinary(windowsBinary),
        ]
        def project = new CreateWrapperProject(stagingDir).crateUniversalMavenProject(pack, resourcesByClassifier)
        def jar = new CompileAndJarProject().compile(project)

        def loader = new URLClassLoader([jar.jarPath.toUri().toURL()] as URL[], this.class.classLoader)
        return Class.forName("com.example.mytool.MytoolUniversal100JarInstaller", true, loader)
    }

    def "detects the host classifier and installs the matching bundled resource"() {
        given:
        def installerClass = compileAndLoadInstaller()
        System.setProperty("os.name", "Linux")
        System.setProperty("os.arch", "amd64")
        def destination = installDir.resolve("installed-linux")

        when:
        def installer = installerClass.getDeclaredConstructor().newInstance()
        installerClass.getMethod("install", Path).invoke(installer, destination)

        then:
        Files.readString(destination) == "linux-content"
    }

    def "detects a different host classifier and installs its own matching resource"() {
        given:
        def installerClass = compileAndLoadInstaller()
        System.setProperty("os.name", "Windows 11")
        System.setProperty("os.arch", "amd64")
        def destination = installDir.resolve("installed-windows")

        when:
        def installer = installerClass.getDeclaredConstructor().newInstance()
        installerClass.getMethod("install", Path).invoke(installer, destination)

        then:
        Files.readString(destination) == "windows-content"
    }

    def "fails clearly when the host platform has no bundled resource"() {
        given:
        def installerClass = compileAndLoadInstaller()
        System.setProperty("os.name", "SunOS")
        System.setProperty("os.arch", "sparc")
        def destination = installDir.resolve("installed-unsupported")

        when:
        def installer = installerClass.getDeclaredConstructor().newInstance()
        installerClass.getMethod("install", Path).invoke(installer, destination)

        then:
        def ex = thrown(InvocationTargetException)
        ex.cause instanceof IllegalStateException
        ex.cause.message.contains("linux-x86_64")
        ex.cause.message.contains("windows-x86_64")
    }
}
