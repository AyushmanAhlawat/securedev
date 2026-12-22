package com.securedev.backend.packages;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;

@Service
public class PackageStorageReporterImpl implements PackageStorageReporter {

    private static final Logger LOGGER = LoggerFactory.getLogger(PackageStorageReporterImpl.class);
    private static final long BYTES_PER_MEGABYTE = 1024L * 1024;

    private final PackageProxyProperties packageProxyProperties;
    private final Path storageRootDirectory;

    public PackageStorageReporterImpl(PackageProxyProperties packageProxyProperties) {
        this.packageProxyProperties = packageProxyProperties;
        this.storageRootDirectory = Paths.get(packageProxyProperties.storageRootDirectory()).toAbsolutePath().normalize();
    }

    @Scheduled(cron = "0 15 4 * * *")
    public void reportDaily() {
        if (packageProxyProperties.enabled()) {
            reportPackageStorage();
        }
    }

    @Override
    public PackageStorageReport reportPackageStorage() {
        long[] npmUsage = usageOf(storageRootDirectory.resolve(PackageProxyServiceImpl.NPM_PROXY_STORAGE_FOLDER));
        long[] cratesUsage = usageOf(storageRootDirectory.resolve(PackageProxyServiceImpl.GATEWAY_STORAGE_FOLDER)
                .resolve("crates"));
        PackageStorageReport packageStorageReport =
                new PackageStorageReport(npmUsage[0], npmUsage[1], cratesUsage[0], cratesUsage[1]);
        // Sizes and counts only: no paths, no package names.
        LOGGER.info("Package storage: npm cache {} MB in {} files, crates cache {} MB in {} files",
                npmUsage[0] / BYTES_PER_MEGABYTE, npmUsage[1], cratesUsage[0] / BYTES_PER_MEGABYTE, cratesUsage[1]);
        return packageStorageReport;
    }

    /** {bytes, files}; a missing folder is {0, 0}. Files.walkFileTree does not follow links by default. */
    private static long[] usageOf(Path directory) {
        long[] usage = new long[2];
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            return usage;
        }
        try {
            Files.walkFileTree(directory, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()) {
                        usage[0] += attributes.size();
                        usage[1]++;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException unreadable) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException walkFailure) {
            LOGGER.warn("Package storage size not fully read ({})", walkFailure.getClass().getSimpleName());
        }
        return usage;
    }
}
