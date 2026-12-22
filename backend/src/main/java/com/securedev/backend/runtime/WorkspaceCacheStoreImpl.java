package com.securedev.backend.runtime;

import com.securedev.backend.company.CompanyFolders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.FileSystemUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.nio.file.StandardOpenOption;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

@Component
public class WorkspaceCacheStoreImpl implements WorkspaceCacheStore {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspaceCacheStoreImpl.class);
    /** Same rule as everywhere else: can never contain "/", "..", or a drive letter. */
    private static final Pattern WORKSPACE_ID_PATTERN = Pattern.compile("^ws-[A-Za-z0-9-]{1,36}$");

    /** CARGO_HOME inside the private cache (see WorkspaceContainerSpecFactoryImpl). */
    static final String CARGO_HOME_FOLDER = "cargo";
    static final String CARGO_CONFIG_FILE = "config.toml";
    /** crates.io is replaced by the package gateway's sparse index (there is no other route anyway). */
    static final String CARGO_PACKAGE_SOURCE_CONFIG = """
            # Written by SecureDev at every container start: crates come only through the package gateway.
            [source.crates-io]
            replace-with = "securedev-packages"

            [source.securedev-packages]
            registry = "sparse+http://packages/crates/index/"
            """;

    private final CompanyFolders companyFolders;

    /** Feature O1: caches live in the current company's folder (data/&lt;companyId&gt;/workspace-caches). */
    public WorkspaceCacheStoreImpl(CompanyFolders companyFolders) {
        this.companyFolders = companyFolders;
    }

    private Path cacheRoot() {
        return companyFolders.currentCompanyFolderOf(CompanyFolders.WORKSPACE_CACHES);
    }

    @Override
    public boolean deleteWorkspaceCache(String workspaceId) {
        if (workspaceId == null || !WORKSPACE_ID_PATTERN.matcher(workspaceId).matches()) {
            LOGGER.error("Workspace cache not deleted: invalid workspace id");
            return false;
        }
        Path workspaceCacheDirectory = cacheRoot().resolve(workspaceId);
        if (!Files.exists(workspaceCacheDirectory, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (!isRealPathStrictlyInsideRoot(workspaceCacheDirectory)) {
            LOGGER.error("Workspace cache of {} not deleted: it is outside the cache root", workspaceId);
            return false;
        }
        try {
            // Removes links themselves and never follows them.
            return FileSystemUtils.deleteRecursively(workspaceCacheDirectory);
        } catch (IOException ioException) {
            LOGGER.warn("Workspace cache of {} not fully deleted ({})", workspaceId, ioException.getClass().getSimpleName());
            return false;
        }
    }

    @Override
    public boolean writeCargoPackageSource(String workspaceId) {
        if (workspaceId == null || !WORKSPACE_ID_PATTERN.matcher(workspaceId).matches()) {
            LOGGER.error("Cargo package source not written: invalid workspace id");
            return false;
        }
        Path workspaceCacheDirectory = cacheRoot().resolve(workspaceId);
        try {
            if (!Files.isDirectory(workspaceCacheDirectory, LinkOption.NOFOLLOW_LINKS)
                    || !isRealPathStrictlyInsideRoot(workspaceCacheDirectory)) {
                LOGGER.error("Cargo package source of {} not written: the cache is not a folder inside the cache root",
                        workspaceId);
                return false;
            }
            // The member can change anything in their cache while the container runs: a link or file named
            // "cargo" is removed (never followed) and replaced by a real folder.
            Path cargoHomeDirectory = workspaceCacheDirectory.resolve(CARGO_HOME_FOLDER);
            if (Files.exists(cargoHomeDirectory, LinkOption.NOFOLLOW_LINKS)
                    && !Files.isDirectory(cargoHomeDirectory, LinkOption.NOFOLLOW_LINKS)) {
                Files.delete(cargoHomeDirectory);
            }
            Files.createDirectories(cargoHomeDirectory);
            // New temp file (never an existing one or a link), then an atomic rename over config.toml: a link
            // there is replaced, not followed.
            Path temporaryConfigFile = cargoHomeDirectory.resolve(".config.toml." + UUID.randomUUID() + ".tmp");
            Files.writeString(temporaryConfigFile, CARGO_PACKAGE_SOURCE_CONFIG, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            Path cargoConfigFile = cargoHomeDirectory.resolve(CARGO_CONFIG_FILE);
            if (Files.isDirectory(cargoConfigFile, LinkOption.NOFOLLOW_LINKS)) {
                FileSystemUtils.deleteRecursively(cargoConfigFile);
            }
            Files.move(temporaryConfigFile, cargoConfigFile, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException ioException) {
            LOGGER.warn("Cargo package source of {} not written ({})", workspaceId, ioException.getClass().getSimpleName());
            return false;
        }
    }

    /** A link named like the workspace is checked by itself (not its target), so it is deleted as a link. */
    private boolean isRealPathStrictlyInsideRoot(Path workspaceCacheDirectory) {
        try {
            Path realRootDirectory = cacheRoot().toRealPath();
            Path realParentDirectory = workspaceCacheDirectory.getParent().toRealPath();
            return realParentDirectory.equals(realRootDirectory);
        } catch (IOException ioException) {
            return false;
        }
    }
}
