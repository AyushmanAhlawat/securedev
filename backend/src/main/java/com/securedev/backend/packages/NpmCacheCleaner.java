package com.securedev.backend.packages;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;
import org.springframework.util.unit.DataSize;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * J5.2: Verdaccio's npm cache has no size cap of its own. Daily at 04:10, when its storage is over
 * {@code securedev.packages.npm-cache-max-size}, whole packages (metadata + tarballs) are deleted, least recently
 * written first, until it is under 80 % of the cap. Verdaccio fetches a deleted package again on the next install.
 */
@Component
public class NpmCacheCleaner {

    private static final Logger LOGGER = LoggerFactory.getLogger(NpmCacheCleaner.class);

    private final Path npmStorage;
    private final long maxBytes;

    @org.springframework.beans.factory.annotation.Autowired
    public NpmCacheCleaner(PackageProxyProperties packageProxyProperties,
                           @Value("${securedev.packages.npm-cache-max-size:10GB}") DataSize maxSize) {
        this(Path.of(packageProxyProperties.storageRootDirectory()).toAbsolutePath().normalize().resolve("npm").resolve("data"),
                maxSize);
    }

    NpmCacheCleaner(Path npmStorage, DataSize maxSize) {
        this.npmStorage = npmStorage;
        this.maxBytes = maxSize.toBytes();
    }

    @Scheduled(cron = "0 10 4 * * *")
    public void trimDaily() {
        try {
            int deleted = trim();
            if (deleted > 0) {
                LOGGER.info("npm cache over its cap: {} least recently used package(s) deleted", deleted);
            }
        } catch (UncheckedIOException ioFailure) {
            LOGGER.warn("npm cache cleanup failed ({})", ioFailure.getCause().getClass().getSimpleName());
        }
    }

    /** @return how many packages were deleted */
    int trim() {
        List<CachedPackage> packages = packages();
        long total = packages.stream().mapToLong(CachedPackage::bytes).sum();
        if (total <= maxBytes) {
            return 0;
        }
        long target = maxBytes / 100 * 80;
        int deleted = 0;
        for (CachedPackage cachedPackage : packages.stream().sorted(Comparator.comparing(CachedPackage::lastWritten)).toList()) {
            if (total <= target) {
                break;
            }
            try {
                FileSystemUtils.deleteRecursively(cachedPackage.folder());
            } catch (IOException deleteFailure) {
                throw new UncheckedIOException(deleteFailure);
            }
            total -= cachedPackage.bytes();
            deleted++;
        }
        return deleted;
    }

    record CachedPackage(Path folder, long bytes, FileTime lastWritten) {
    }

    /** data/<name> and data/@scope/<name>; links are never followed. */
    private List<CachedPackage> packages() {
        List<CachedPackage> packages = new ArrayList<>();
        for (Path entry : children(npmStorage)) {
            if (entry.getFileName().toString().startsWith("@")) {
                children(entry).forEach(scoped -> packages.add(measure(scoped)));
            } else {
                packages.add(measure(entry));
            }
        }
        return packages;
    }

    private static List<Path> children(Path folder) {
        if (!Files.isDirectory(folder, LinkOption.NOFOLLOW_LINKS)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.list(folder)) {
            return entries.filter(entry -> Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)).toList();
        } catch (IOException listFailure) {
            throw new UncheckedIOException(listFailure);
        }
    }

    private static CachedPackage measure(Path folder) {
        long[] bytes = {0};
        FileTime[] newest = {FileTime.fromMillis(0)};
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (attributes.isRegularFile()) {
                        bytes[0] += attributes.size();
                        if (attributes.lastModifiedTime().compareTo(newest[0]) > 0) {
                            newest[0] = attributes.lastModifiedTime();
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException walkFailure) {
            throw new UncheckedIOException(walkFailure);
        }
        return new CachedPackage(folder, bytes[0], newest[0]);
    }
}
