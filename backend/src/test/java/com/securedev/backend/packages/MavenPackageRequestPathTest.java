package com.securedev.backend.packages;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** T-G1: Maven jars through the gateway become package requests (groupId:artifactId); poms and metadata do not. */
class MavenPackageRequestPathTest {

    @Test
    void jarsAreCountedPomsAndMetadataAreNot() {
        assertEquals(Optional.of(new PackageRequestLogImporterImpl.RequestedPackage(PackageEcosystem.MAVEN,
                        "org.junit.jupiter:junit-jupiter-api", "5.11.4")),
                PackageRequestLogImporterImpl.requestedPackageOf(
                        "/maven2/org/junit/jupiter/junit-jupiter-api/5.11.4/junit-jupiter-api-5.11.4.jar"));
        assertEquals(Optional.of(new PackageRequestLogImporterImpl.RequestedPackage(PackageEcosystem.MAVEN,
                        "org.apache.maven.plugins:maven-surefire-plugin", "3.5.2")),
                PackageRequestLogImporterImpl.requestedPackageOf(
                        "/maven2/org/apache/maven/plugins/maven-surefire-plugin/3.5.2/maven-surefire-plugin-3.5.2-sources.jar"));
        for (String notCounted : new String[] {
                "/maven2/org/junit/jupiter/junit-jupiter-api/5.11.4/junit-jupiter-api-5.11.4.pom",
                "/maven2/org/junit/jupiter/junit-jupiter-api/maven-metadata.xml",
                "/maven2/org/junit/jupiter/junit-jupiter-api/5.11.4/other-5.11.4.jar",
                "/maven2/x.jar",
                "/maven2/../etc/passwd.jar"}) {
            assertEquals(Optional.empty(), PackageRequestLogImporterImpl.requestedPackageOf(notCounted), notCounted);
        }
    }
}
