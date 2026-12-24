package com.securedev.backend.packages;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** J5.2: over its cap, the npm cache loses whole packages, least recently written first, down to 80 %. */
class NpmCacheCleanerTest {

    private Path storage;

    @BeforeEach
    void storage() throws IOException {
        storage = Files.createTempDirectory("securedev-npm").resolve("data");
        Files.createDirectories(storage);
    }

    @AfterEach
    void cleanUp() throws IOException {
        FileSystemUtils.deleteRecursively(storage.getParent());
    }

    @Test
    void theOldestPackagesGoFirstUntilUnderEightyPercent() throws IOException {
        cachedPackage("left-pad", 300, 30);
        cachedPackage("@types/node", 300, 20);
        cachedPackage("react", 300, 10);
        cachedPackage("vite", 300, 1);
        NpmCacheCleaner cleaner = new NpmCacheCleaner(storage, DataSize.ofKilobytes(1000));
        assertEquals(2, cleaner.trim(), "1200 KB > 1000 KB: down to 600 KB (≤ 800)");
        assertFalse(Files.exists(storage.resolve("left-pad")));
        assertFalse(Files.exists(storage.resolve("@types/node")));
        assertTrue(Files.isDirectory(storage.resolve("@types")), "the scope folder stays");
        assertTrue(Files.exists(storage.resolve("react/package.json")) && Files.exists(storage.resolve("vite/package.json")));
        assertEquals(0, cleaner.trim(), "under the cap: nothing");
    }

    @Test
    void linksAreNeverFollowed() throws IOException {
        Path outside = Files.createDirectories(storage.getParent().resolve("outside"));
        Files.write(outside.resolve("big.bin"), new byte[600 * 1024]);
        Files.createSymbolicLink(storage.resolve("evil"), outside);
        cachedPackage("react", 300, 1);
        assertEquals(0, new NpmCacheCleaner(storage, DataSize.ofKilobytes(500)).trim());
        assertTrue(Files.exists(outside.resolve("big.bin")));
    }

    private void cachedPackage(String name, int kilobytes, int daysAgo) throws IOException {
        Path folder = Files.createDirectories(storage.resolve(name));
        Path tarball = folder.resolve(name.replace('/', '-').replace("@", "") + "-1.0.0.tgz");
        Files.write(tarball, new byte[kilobytes * 1024]);
        Files.writeString(folder.resolve("package.json"), "{}");
        FileTime when = FileTime.from(Instant.now().minus(daysAgo, ChronoUnit.DAYS));
        Files.setLastModifiedTime(tarball, when);
        Files.setLastModifiedTime(folder.resolve("package.json"), when);
    }
}
