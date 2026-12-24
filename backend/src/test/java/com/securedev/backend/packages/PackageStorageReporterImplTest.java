package com.securedev.backend.packages;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Feature I2 (P.13): sizes and counts of the two caches; links are not followed, a missing cache is zero. */
class PackageStorageReporterImplTest {

    @TempDir
    Path temporaryDirectory;

    @Test
    void countsBothCachesWithoutFollowingLinks() throws IOException {
        Path storageRoot = temporaryDirectory.resolve("package-store");
        Files.createDirectories(storageRoot.resolve("npm/data/express"));
        Files.write(storageRoot.resolve("npm/data/express/express-4.21.2.tgz"), new byte[1000]);
        Files.write(storageRoot.resolve("npm/data/express/package.json"), new byte[200]);
        Files.createDirectories(storageRoot.resolve("gateway/crates/a/bc"));
        Files.write(storageRoot.resolve("gateway/crates/a/bc/0123"), new byte[300]);
        Path outsideFile = Files.write(temporaryDirectory.resolve("outside.bin"), new byte[1_000_000]);
        Files.createSymbolicLink(storageRoot.resolve("npm/data/link.bin"), outsideFile);
        Files.createSymbolicLink(storageRoot.resolve("gateway/crates/linked-folder"), temporaryDirectory);

        PackageStorageReporter.PackageStorageReport packageStorageReport = reporterFor(storageRoot).reportPackageStorage();

        assertEquals(new PackageStorageReporter.PackageStorageReport(1200, 2, 300, 1), packageStorageReport);
    }

    @Test
    void missingCachesAreZero() {
        assertEquals(new PackageStorageReporter.PackageStorageReport(0, 0, 0, 0),
                reporterFor(temporaryDirectory.resolve("nothing-here")).reportPackageStorage());
    }

    private static PackageStorageReporter reporterFor(Path storageRoot) {
        return new PackageStorageReporterImpl(new PackageProxyProperties(true, "g", "n", storageRoot.toString(), 1.0, 1L,
                1.0, 1L, 1, 50, 300, 128, "1g", "1g", Duration.ofDays(30), Duration.ofSeconds(30)));
    }
}
