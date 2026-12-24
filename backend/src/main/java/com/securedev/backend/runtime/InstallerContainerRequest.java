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
 * @param egressNetwork      J1.8: the restricted installer network, or null for Docker's bridge (development)
 * @param extraHosts         J1.8: "host:gateway-ip" for each allowed download host
 */
public record InstallerContainerRequest(String imageName, List<String> miseArguments, Path storeDirectoryPath,
                                        boolean lockedInstall, String egressNetwork, List<String> extraHosts) {

    public InstallerContainerRequest {
        miseArguments = List.copyOf(miseArguments);
        extraHosts = extraHosts == null ? List.of() : List.copyOf(extraHosts);
    }

    public InstallerContainerRequest(String imageName, List<String> miseArguments, Path storeDirectoryPath) {
        this(imageName, miseArguments, storeDirectoryPath, false);
    }

    public InstallerContainerRequest(String imageName, List<String> miseArguments, Path storeDirectoryPath,
                                     boolean lockedInstall) {
        this(imageName, miseArguments, storeDirectoryPath, lockedInstall, null, List.of());
    }

    @Override
    public String toString() {
        return "InstallerContainerRequest" + miseArguments;
    }
}
