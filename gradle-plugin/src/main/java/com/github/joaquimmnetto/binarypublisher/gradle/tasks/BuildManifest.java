package com.github.joaquimmnetto.binarypublisher.gradle.tasks;

import com.github.joaquimmnetto.binarypublisher.domain.BuiltJar;
import com.github.joaquimmnetto.binarypublisher.domain.BuiltPackageVersion;
import com.github.joaquimmnetto.binarypublisher.domain.VersionMetadata;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Serializes {@link BuiltPackageVersion} outputs between {@link BuildBinaryPackagesTask} and
 * {@link PublishBinaryPackagesTask} using flat {@link String}-based wire DTOs so Gson never
 * reflects into {@link Path} or {@link Optional} under JDK 17/21 module encapsulation.
 */
public final class BuildManifest {

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private BuildManifest() {
    }

    public static void write(Path manifestFile, List<BuiltPackageVersion> versions) throws IOException {
        var normalizedManifest = Objects.requireNonNull(manifestFile, "manifestFile cannot be null")
                .toAbsolutePath().normalize();
        Objects.requireNonNull(versions, "versions cannot be null");

        var versionDtos = new ArrayList<VersionDto>(versions.size());
        for (var version : versions) {
            versionDtos.add(toDto(version));
        }

        if (normalizedManifest.getParent() != null) {
            Files.createDirectories(normalizedManifest.getParent());
        }
        Files.writeString(normalizedManifest, GSON.toJson(versionDtos), StandardCharsets.UTF_8);
    }

    public static List<BuiltPackageVersion> read(Path manifestFile) throws IOException {
        var normalizedManifest = Objects.requireNonNull(manifestFile, "manifestFile cannot be null")
                .toAbsolutePath().normalize();
        var json = Files.readString(normalizedManifest, StandardCharsets.UTF_8);
        var dtos = GSON.fromJson(json, VersionDto[].class);
        if (dtos == null) {
            return List.of();
        }
        var result = new ArrayList<BuiltPackageVersion>(dtos.length);
        for (var dto : dtos) {
            result.add(fromDto(dto));
        }
        return List.copyOf(result);
    }

    private static VersionDto toDto(BuiltPackageVersion version) {
        var dto = new VersionDto();
        dto.group = version.group();
        dto.artifactId = version.artifactId();
        dto.version = version.version();
        dto.jars = new ArrayList<>(version.jars().size());
        for (var jar : version.jars()) {
            var jarDto = new JarDto();
            jarDto.jarPath = toNormalizedString(jar.jarPath());
            jarDto.pomPath = toNormalizedString(jar.pomPath());
            jarDto.group = jar.group();
            jarDto.artifactId = jar.artifactId();
            jarDto.version = jar.version();
            jarDto.classifier = jar.classifier();
            jarDto.packagedBinaryPath = jar.packagedBinaryPath()
                    .map(BuildManifest::toNormalizedString)
                    .orElse(null);
            dto.jars.add(jarDto);
        }
        dto.metadata = version.metadata().map(meta -> {
            var metaDto = new MetadataDto();
            metaDto.group = meta.group();
            metaDto.artifactId = meta.artifactId();
            metaDto.version = meta.version();
            metaDto.aggregatorPomPath = toNormalizedString(meta.aggregatorPomPath());
            metaDto.gradleModulePath = meta.gradleModulePath()
                    .map(BuildManifest::toNormalizedString)
                    .orElse(null);
            return metaDto;
        }).orElse(null);
        return dto;
    }

    private static BuiltPackageVersion fromDto(VersionDto dto) {
        var jars = new ArrayList<BuiltJar>(dto.jars == null ? 0 : dto.jars.size());
        if (dto.jars != null) {
            for (var jarDto : dto.jars) {
                jars.add(new BuiltJar(
                        toAbsolutePath(jarDto.jarPath),
                        toAbsolutePath(jarDto.pomPath),
                        jarDto.group,
                        jarDto.artifactId,
                        jarDto.version,
                        jarDto.classifier,
                        toOptionalAbsolutePath(jarDto.packagedBinaryPath)));
            }
        }
        Optional<VersionMetadata> metadata = Optional.ofNullable(dto.metadata).map(metaDto ->
                new VersionMetadata(
                        metaDto.group,
                        metaDto.artifactId,
                        metaDto.version,
                        toAbsolutePath(metaDto.aggregatorPomPath),
                        toOptionalAbsolutePath(metaDto.gradleModulePath)));
        return new BuiltPackageVersion(dto.group, dto.artifactId, dto.version, jars, metadata);
    }

    private static String toNormalizedString(Path path) {
        return path.toAbsolutePath().normalize().toString();
    }

    private static Path toAbsolutePath(String value) {
        return Paths.get(Objects.requireNonNull(value, "manifest path cannot be null"))
                .toAbsolutePath().normalize();
    }

    private static Optional<Path> toOptionalAbsolutePath(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(toAbsolutePath(value));
    }

    private static final class VersionDto {
        String group;
        String artifactId;
        String version;
        List<JarDto> jars;
        MetadataDto metadata;
    }

    private static final class JarDto {
        String jarPath;
        String pomPath;
        String group;
        String artifactId;
        String version;
        String classifier;
        String packagedBinaryPath;
    }

    private static final class MetadataDto {
        String group;
        String artifactId;
        String version;
        String aggregatorPomPath;
        String gradleModulePath;
    }
}
