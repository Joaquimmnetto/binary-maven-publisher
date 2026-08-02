//package org.example.service;
//
//import java.io.IOException;
//import java.io.InputStream;
//import java.nio.file.Files;
//import java.nio.file.Path;
//import java.nio.file.StandardCopyOption;
//import java.util.Objects;
//import java.util.zip.ZipEntry;
//import java.util.zip.ZipInputStream;
//
//public class WrapperClassName {
//
//    public static final String PACKAGE_GROUP = "com.java";
//    public static final String PACKAGE_NAME = "java";
//    public static final String PACKAGE_VERSION = "1.17.0";
//
//    public static final String[] PACKAGED_RESOURCES = new String[] {
//        "java"
//    };
//
//
//    public void install(Path destination) throws IOException {
//        installResource(destination, PACKAGED_RESOURCES[0]);
//    }
//
//    public boolean isFolderResource(String resource) throws IOException {
//        try (var resourceStream = getClass().getResourceAsStream(resource)) {
//            return !isZipFile(Objects.requireNonNull(resourceStream));
//        }
//    }
//
//    public void installResource(Path destination, String resource) throws IOException {
//        if(isFolderResource(resource)) {
//            try (var zipResource = getClass().getResourceAsStream(resource)) {
//                if(zipResource == null) {
//                    throw new IllegalArgumentException("Cannot find resource named:" + resource);
//                }
//                Files.createDirectories(destination);
//                extractZipFile(destination, zipResource);
//            }
//        } else {
//            try (var resIs = getClass().getResourceAsStream(resource)) {
//                if(resIs == null) {
//                    throw new IllegalArgumentException("Cannot find resource named: " + resource);
//                }
//                Files.copy(Objects.requireNonNull(resIs), destination);
//                destination.toFile().setExecutable(true);
//            }
//        }
//    }
//
//    public boolean isZipFile(InputStream is) throws IOException {
//        is.mark(4);
//        byte[] b = is.readNBytes(4);
//        is.reset();
//        return b.length == 4 && b[0] == 0x50 && b[1] == 0x4B && b[2] == 0x03 && b[3] == 0x04;
//    }
//
//    public void extractZipFile(Path destDir, InputStream zipStream) throws IOException {
//
//        try (ZipInputStream zipIn = new ZipInputStream(zipStream)) {
//            ZipEntry entry;
//            while ((entry = zipIn.getNextEntry()) != null) {
//                Path filePath = destDir.resolve(entry.getName());
//
//                // Security check: prevent Zip Slip vulnerability
//                if (!filePath.normalize().startsWith(destDir.normalize())) {
//                    throw new SecurityException("Bad zip entry: " + entry.getName());
//                }
//
//                if (entry.isDirectory()) {
//                    Files.createDirectories(filePath);
//                } else {
//                    if (filePath.getParent() != null) {
//                        Files.createDirectories(filePath.getParent());
//                    }
//                    Files.copy(zipIn, filePath, StandardCopyOption.REPLACE_EXISTING);
//                }
//                zipIn.closeEntry();
//            }
//        }
//    }
//}