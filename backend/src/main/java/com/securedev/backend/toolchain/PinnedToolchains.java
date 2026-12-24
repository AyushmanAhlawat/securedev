package com.securedev.backend.toolchain;

import java.util.List;
import java.util.Optional;

/**
 * T-G1: tools installed from SecureDev's own lock (resources/toolchain/pinned-tools.lock) instead of "the newest
 * matching version": Temurin JDK 17 and 21, Maven 3.9 — exact version and checksum per platform, verified by mise.
 * SecureDev's exact version is the plain number (java "21.0.13", maven "3.9.16"); the lock keeps mise's own name.
 */
public interface PinnedToolchains {

    /**
     * @param specifier    what a mise.toml asks for to get this entry from the lock, e.g. "temurin-21"
     * @param miseVersion  mise's version name, e.g. "temurin-21.0.13.1+2.0.LTS"
     * @param exactVersion SecureDev's, e.g. "21.0.13" (store folder and approval)
     * @param lockEntry    this entry's lockfile text (its [[tools.x]] table and platform tables)
     */
    record PinnedToolchain(String toolName, String requestedVersion, String specifier, String miseVersion,
                           String exactVersion, String lockEntry) {
    }

    boolean isPinned(String toolName);

    /** The pinned entry for an approved request ("21", "3.9"). */
    Optional<PinnedToolchain> findByRequestedVersion(String toolName, String requestedVersion);

    Optional<PinnedToolchain> findByExactVersion(String toolName, String exactVersion);

    List<PinnedToolchain> all();
}
