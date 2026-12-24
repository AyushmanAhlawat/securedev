package com.securedev.backend.runtime;

import java.nio.file.Path;
import java.util.List;

/**
 * One short-lived mise run on the server side (decision 10): network on, NO workspace or repo mounted.
 *
 * @param imageName          the installer image (securedev-base)
 * @param miseArguments      e.g. ["install", "node@22.24.0"] or ["latest", "node@22"]; checked by the factory
 * @param storeDirectoryPath staging folder mounted rw at /store (MISE_DATA_DIR), or null for none
 * @param lockedInstall      T-G1: run in /store/.lock (a mise.toml + mise.lock the backend wrote there) with mise's
 *                           locked mode: only that exact version, only with the lock's checksum
 */
public record InstallerContainerRequest(String imageName, List<String> miseArguments, Path storeDirectoryPath,
                                        boolean lockedInstall) {

    public InstallerContainerRequest {
        miseArguments = List.copyOf(miseArguments);
    }

    public InstallerContainerRequest(String imageName, List<String> miseArguments, Path storeDirectoryPath) {
        this(imageName, miseArguments, storeDirectoryPath, false);
    }

    @Override
    public String toString() {
        return "InstallerContainerRequest" + miseArguments;
    }
}
