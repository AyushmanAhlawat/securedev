package com.securedev.backend.toolchain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T-G1: the pinned lock, the versions Java projects ask for, and what their build files propose. */
class JavaToolchainRulesTest {

    @Test
    void thePinnedLockHasTemurin17And21AndMavenWithChecksumsForBothPlatforms() {
        PinnedToolchainsImpl pinned = new PinnedToolchainsImpl();
        assertTrue(pinned.isPinned("java") && pinned.isPinned("maven"));
        assertFalse(pinned.isPinned("node"), "node keeps resolving the newest approved version");
        PinnedToolchains.PinnedToolchain java21 = pinned.findByRequestedVersion("java", "21").orElseThrow();
        assertEquals("21.0.13", java21.exactVersion());
        assertTrue(java21.miseVersion().startsWith("temurin-21.0.13"));
        assertTrue(java21.lockEntry().contains("[tools.java.\"platforms.linux-arm64\"]")
                && java21.lockEntry().contains("[tools.java.\"platforms.linux-x64\"]"));
        assertFalse(java21.lockEntry().contains("temurin-17"), "one entry only");
        assertEquals("17.0.21", pinned.findByRequestedVersion("java", "17").orElseThrow().exactVersion());
        assertEquals("3.9.16", pinned.findByRequestedVersion("maven", "3.9").orElseThrow().exactVersion());
        assertEquals(Optional.empty(), pinned.findByRequestedVersion("java", "25"));
        assertEquals(java21, pinned.findByExactVersion("java", "21.0.13").orElseThrow());
    }

    @Test
    void aLockEntryWithoutAChecksumForAPlatformIsRefused() {
        String withoutX64Checksum = """
                lockfile_version = 3

                [[tools.maven]]
                version = "3.9.16"
                specifiers = ["3.9"]

                [tools.maven."platforms.linux-arm64"]
                checksum = "sha512:abc"
                url = "https://example.invalid/m.tar.gz"

                [tools.maven."platforms.linux-x64"]
                url = "https://example.invalid/m.tar.gz"
                """;
        assertThrows(IllegalStateException.class, () -> new PinnedToolchainsImpl(withoutX64Checksum));
        assertThrows(IllegalStateException.class, () -> new PinnedToolchainsImpl("lockfile_version = 3\n"));
    }

    @Test
    void javaAndMavenVersionsAreNormalized() {
        assertEquals("21", ToolchainToolNames.normalizeRequestedVersion("java", "temurin-21"));
        assertEquals("17", ToolchainToolNames.normalizeRequestedVersion("java", "17.0.2"));
        assertEquals("21", ToolchainToolNames.normalizeRequestedVersion("java", " 21 "));
        assertEquals("3.9", ToolchainToolNames.normalizeRequestedVersion("maven", "3.9.16"));
        assertEquals("22.11", ToolchainToolNames.normalizeRequestedVersion("node", "22.11"), "others unchanged");
        assertEquals("corretto-21", ToolchainToolNames.normalizeRequestedVersion("java", "corretto-21"),
                "another vendor stays as it is (and is then not a valid request)");
        assertFalse(ToolchainToolNames.isValidRequestedVersion("java", "corretto-21"));
    }

    @Test
    void javaBuildFilesProposeThePinnedJdkThatCompilesTheirRelease() {
        assertEquals(Map.of("maven", "3.9", "java", "17"),
                JavaBuildFiles.propose(Map.of("pom.xml", "<properties><maven.compiler.release>11</maven.compiler.release></properties>")));
        assertEquals(Map.of("maven", "3.9", "java", "21"),
                JavaBuildFiles.propose(Map.of("pom.xml", "<properties><java.version>21</java.version></properties>")));
        assertEquals(Map.of("maven", "3.9", "java", "17"),
                JavaBuildFiles.propose(Map.of("pom.xml", "<maven.compiler.source>1.8</maven.compiler.source>")));
        assertEquals(Map.of("maven", "3.9", "java", "21"), JavaBuildFiles.propose(Map.of("pom.xml", "<project/>")), "no release: 21");
        assertEquals(Map.of("maven", "3.9"), JavaBuildFiles.propose(Map.of("pom.xml", "<java.version>25</java.version>")),
                "newer than 21: no pinned JDK yet");
        assertEquals(Map.of("java", "17"), JavaBuildFiles.propose(Map.of("build.gradle.kts",
                "java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }")));
        assertEquals(Map.of("java", "21"), JavaBuildFiles.propose(Map.of("build.gradle", "sourceCompatibility = JavaVersion.VERSION_21")));
        assertEquals(Map.of("maven", "3.9", "java", "17"), JavaBuildFiles.propose(Map.of(".java-version", "temurin-17.0.9\n",
                "pom.xml", "<java.version>21</java.version>")), ".java-version wins");
        assertEquals(Map.of(), JavaBuildFiles.propose(Map.of("package.json", "{}")));
        assertEquals(List.of(".java-version", "pom.xml", "build.gradle", "build.gradle.kts"), JavaBuildFiles.FILE_NAMES);
    }

    @Test
    void miseFilesNameJavaTheirOwnWay() {
        MiseToolsFile miseToolsFile = new MiseToolsFileReaderImpl().readMiseToolsFile("mise.toml", """
                [tools]
                java = "temurin-21"
                maven = "3.9.16"
                """);
        assertEquals(Map.of("java", "21", "maven", "3.9"), miseToolsFile.requestedVersions());
    }
}
