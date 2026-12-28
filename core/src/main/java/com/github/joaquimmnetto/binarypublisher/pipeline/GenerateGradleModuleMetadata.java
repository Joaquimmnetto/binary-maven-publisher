package com.github.joaquimmnetto.binarypublisher.pipeline;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar;
import com.github.joaquimmnetto.binarypublisher.domain.PackageDescription;
import com.github.joaquimmnetto.binarypublisher.domain.PlatformPublication;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates Gradle Module Metadata ({@code .module}) with {@code java-api} and {@code java-runtime}
 * variants per auto-selectable platform classifier.
 */
public class GenerateGradleModuleMetadata {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    public Path generate(List<BuiltJar> builtJars, Path outputDir) throws IOException {
        if (builtJars.isEmpty()) {
            throw new IllegalArgumentException("builtJars cannot be empty");
        }
        BuiltJar first = builtJars.get(0);
        String groupId = first.group();
        String artifactId = first.artifactId();
        String version = first.version();

        List<BuiltJar> sorted = builtJars.stream()
                .sorted(Comparator.comparing(BuiltJar::classifier))
                .toList();

        List<Map<String, Object>> variants = new ArrayList<>();
        for (BuiltJar jar : sorted) {
            if (PackageDescription.UNIVERSAL_CLASSIFIER.equals(jar.classifier())) {
                continue;
            }
            PlatformPublication platform = PlatformPublication.parse(jar.classifier());
            if (!platform.autoSelectableOnHost()) {
                continue;
            }
            String fileName = artifactId + "-" + version + "-" + jar.classifier() + ".jar";
            long size = Files.size(jar.jarPath());
            String sha512 = sha512Hex(jar.jarPath());

            Map<String, Object> fileEntry = new LinkedHashMap<>();
            fileEntry.put("name", fileName);
            fileEntry.put("url", fileName);
            fileEntry.put("size", size);
            fileEntry.put("sha512", sha512);

            String baseName = platform.gradleVariantName();
            variants.add(variantEntry(baseName + "Api",
                    platform.gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_API), fileEntry));
            variants.add(variantEntry(baseName + "Runtime",
                    platform.gradleVariantAttributes(PlatformPublication.GRADLE_USAGE_RUNTIME), fileEntry));
        }

        if (variants.isEmpty()) {
            throw new IllegalArgumentException(
                    "no auto-selectable platform classifiers in builtJars for Gradle module metadata");
        }

        Map<String, Object> attributes = new LinkedHashMap<>();
        attributes.put("org.gradle.status", "release");

        Map<String, Object> component = new LinkedHashMap<>();
        component.put("group", groupId);
        component.put("module", artifactId);
        component.put("version", version);
        component.put("attributes", attributes);

        Map<String, Object> module = new LinkedHashMap<>();
        module.put("formatVersion", "1.1");
        module.put("component", component);
        module.put("variants", variants);

        Files.createDirectories(outputDir);
        Path modulePath = outputDir.resolve(artifactId + "-" + version + ".module");
        Files.writeString(modulePath, GSON.toJson(module), StandardCharsets.UTF_8);
        return modulePath;
    }

    private static Map<String, Object> variantEntry(String name, Map<String, String> attributes, Map<String, Object> fileEntry) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", name);
        entry.put("attributes", attributes);
        entry.put("files", List.of(fileEntry));
        return entry;
    }

    private static String sha512Hex(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-512");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-512 algorithm unavailable", e);
        }
        try (InputStream input = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
