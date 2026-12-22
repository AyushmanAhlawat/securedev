package com.securedev.backend.toolchain;

import com.securedev.backend.runtime.FakeWorkspaceContainerRuntime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Feature I (M.7): only versions that no project confirmed AND nobody used for 30 days are deleted. */
class ToolchainStoreCleanerImplTest {

    private static final Instant NOW = Instant.parse("2026-12-17T03:30:00Z");

    @TempDir
    Path temporaryDirectory;

    private final ToolchainInstallRepository toolchainInstallRepository = mock(ToolchainInstallRepository.class);
    private final ProjectToolchainRepository projectToolchainRepository = mock(ProjectToolchainRepository.class);
    private Path storeRoot;
    private ToolchainStoreCleaner toolchainStoreCleaner;

    @BeforeEach
    void setUp() throws IOException {
        storeRoot = Files.createDirectories(temporaryDirectory.toRealPath().resolve("toolchain-store"));
        ToolchainProperties toolchainProperties = new ToolchainProperties(storeRoot.toString(), "securedev-base:1",
                Map.of(), Duration.ofDays(30), 2, 20, Duration.ofMinutes(1), false);
        toolchainStoreCleaner = new ToolchainStoreCleanerImpl(toolchainInstallRepository, projectToolchainRepository,
                new ToolchainStoreLocatorImpl(toolchainProperties, new FakeWorkspaceContainerRuntime()),
                toolchainProperties, Clock.fixed(NOW, ZoneOffset.UTC));
        when(projectToolchainRepository.existsByToolNameAndExactVersionAndState(anyString(), anyString(),
                eq(ProjectToolchainState.CONFIRMED))).thenReturn(false);
    }

    private ToolchainInstall readyInstallOnDisk(String toolName, String version, Duration lastUsedAgo) throws IOException {
        Files.createDirectories(storeRoot.resolve("linux-arm64").resolve(toolName).resolve(version).resolve("bin"));
        ToolchainInstall toolchainInstall = new ToolchainInstall(toolName, version, "linux-arm64");
        toolchainInstall.markReady("bin", 1, "0".repeat(64));
        toolchainInstall.markUsed(NOW.minus(lastUsedAgo));
        return toolchainInstall;
    }

    @Test
    void deletesOnlyOldUnconfirmedVersions() throws IOException {
        ToolchainInstall oldUnused = readyInstallOnDisk("node", "18.20.0", Duration.ofDays(31));
        ToolchainInstall oldButConfirmed = readyInstallOnDisk("node", "22.24.0", Duration.ofDays(90));
        ToolchainInstall recentlyUsed = readyInstallOnDisk("pnpm", "9.15.9", Duration.ofDays(5));
        ToolchainInstall stillInstalling = new ToolchainInstall("yarn", "4.5.3", "linux-arm64");
        stillInstalling.markInstalling();
        ReflectionTestUtils.setField(stillInstalling, "createdAt", NOW.minus(Duration.ofDays(60)));
        when(projectToolchainRepository.existsByToolNameAndExactVersionAndState("node", "22.24.0",
                ProjectToolchainState.CONFIRMED)).thenReturn(true);
        when(toolchainInstallRepository.findAllByArchitecture("linux-arm64"))
                .thenReturn(List.of(oldUnused, oldButConfirmed, recentlyUsed, stillInstalling));

        assertEquals(1, toolchainStoreCleaner.deleteUnusedToolchains());

        assertFalse(Files.exists(storeRoot.resolve("linux-arm64/node/18.20.0")));
        assertTrue(Files.isDirectory(storeRoot.resolve("linux-arm64/node/22.24.0")), "confirmed by a project: kept");
        assertTrue(Files.isDirectory(storeRoot.resolve("linux-arm64/pnpm/9.15.9")), "used recently: kept");
        verify(toolchainInstallRepository).delete(oldUnused);
        verify(toolchainInstallRepository, never()).delete(oldButConfirmed);
        verify(toolchainInstallRepository, never()).delete(recentlyUsed);
        verify(toolchainInstallRepository, never()).delete(stillInstalling);
    }

    @Test
    void neverDeletesThroughALinkOutOfTheStore() throws IOException {
        Path outsideDirectory = Files.createDirectories(temporaryDirectory.toRealPath().resolve("outside/keep-me"));
        Files.createDirectories(storeRoot.resolve("linux-arm64/node"));
        Files.createSymbolicLink(storeRoot.resolve("linux-arm64/node/18.20.0"), outsideDirectory);
        ToolchainInstall linkedInstall = new ToolchainInstall("node", "18.20.0", "linux-arm64");
        linkedInstall.markReady("bin", 1, "0".repeat(64));
        linkedInstall.markUsed(NOW.minus(Duration.ofDays(100)));
        when(toolchainInstallRepository.findAllByArchitecture("linux-arm64")).thenReturn(List.of(linkedInstall));

        assertEquals(0, toolchainStoreCleaner.deleteUnusedToolchains());
        assertTrue(Files.isDirectory(outsideDirectory));
        verify(toolchainInstallRepository, never()).delete(linkedInstall);
    }
}
