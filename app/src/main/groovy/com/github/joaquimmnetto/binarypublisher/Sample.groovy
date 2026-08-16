package com.github.joaquimmnetto.binarypublisher
//package org.example
//
//import java.nio.file.Files
//import java.nio.file.Path
//import java.nio.file.Paths
//
//class Sample {
//
//    def main(String[] args) {
//        def installationDir = Paths.get("node-installations")
//        Path versionDir = NodeJarResource.installInVersionDir(installationDir, override: true)
//        def nodeBin = Files.walk(versionDir)
//                .filter { it.parent.fileName.toString() == "bin"}
//                .filter { it.fileName.toString() == "node"}
//                .findFirst().orElseThrow()
//        def npmBin = Files.walk(versionDir)
//                .filter { it.parent.fileName.toString() == "bin"}
//                .filter { it.fileName.toString() == "npm"}
//                .findFirst().orElseThrow()
//        def nodeRoot = nodeBin.parent.parent
//
//    }
//}
