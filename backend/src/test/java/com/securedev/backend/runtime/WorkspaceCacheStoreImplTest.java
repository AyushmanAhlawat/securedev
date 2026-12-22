package com.securedev.backend.runtime;

import com.securedev.backend.company.CompanyFolders;
import com.securedev.backend.company.TestCompanies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature I (I3-B2): a deleted workspace's private cache (build output) is deleted, and nothing else. */
class WorkspaceCacheStoreImplTest {

    @TempDir
    Path temporaryDirectory;

    private Path cacheRoot;
    private Path outsideDirectory;
    private WorkspaceCacheStore workspaceCacheStore;

    @BeforeEach
    void setUp() throws IOException {
        Path rootDirectory = temporaryDirectory.toRealPath();
        cacheRoot = Files.createDirectories(rootDirectory.resolve("workspace-caches"));
        outsideDirectory = Files.createDirectories(rootDirectory.resolve("outside"));
        Files.writeString(outsideDirectory.resolve("keep.txt"), "must survive\n");
        workspaceCacheStore = new WorkspaceCacheStoreImpl(TestCompanies.mappedFolders(
                java.util.Map.of(CompanyFolders.WORKSPACE_CACHES, cacheRoot)));
    }

    @Test
    void deletesTheWorkspacesCacheWithItsBuildOutputAndKeepsOthers() throws IOException {
        Files.createDirectories(cacheRoot.resolve("ws-gone1234/cargo-target/debug"));
        Files.writeString(cacheRoot.resolve("ws-gone1234/cargo-target/debug/app"), "binary\n");
        Files.createDirectories(cacheRoot.resolve("ws-keep1234/npm"));

        assertTrue(workspaceCacheStore.deleteWorkspaceCache("ws-gone1234"));

        assertFalse(Files.exists(cacheRoot.resolve("ws-gone1234")));
        assertTrue(Files.isDirectory(cacheRoot.resolve("ws-keep1234/npm")));
        assertTrue(Files.isDirectory(cacheRoot), "the root itself stays");
        assertFalse(workspaceCacheStore.deleteWorkspaceCache("ws-gone1234"), "already gone: no-op");
    }

    @Test
    void neverFollowsLinksOrLeavesTheRoot() throws IOException {
        Files.createSymbolicLink(cacheRoot.resolve("ws-link1234"), outsideDirectory);
        Files.createDirectories(cacheRoot.resolve("ws-inner123"));
        Files.createSymbolicLink(cacheRoot.resolve("ws-inner123/escape"), outsideDirectory);

        workspaceCacheStore.deleteWorkspaceCache("ws-link1234");
        workspaceCacheStore.deleteWorkspaceCache("ws-inner123");

        assertTrue(Files.exists(outsideDirectory.resolve("keep.txt")), "link targets are never deleted");
        assertFalse(Files.exists(cacheRoot.resolve("ws-inner123")));
        for (String badWorkspaceId : new String[]{null, "", "..", "../outside", "ws-a/b", "outside"}) {
            assertFalse(workspaceCacheStore.deleteWorkspaceCache(badWorkspaceId));
        }
        assertTrue(Files.exists(outsideDirectory.resolve("keep.txt")));
    }
}
