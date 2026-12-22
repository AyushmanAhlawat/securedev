package com.securedev.backend.toolchain;

import java.util.Optional;

/**
 * Fills the shared toolchain store, one tool@version@architecture at a time (never twice at once).
 * Installs run in the background in the installer container; a version is READY only after a
 * successful install has been moved into the store.
 */
public interface ToolchainInstallService {

    /**
     * Queues the install unless it is READY (and still on disk) or already queued/running.
     *
     * @return the state right after the call (READY, QUEUED, INSTALLING, or FAILED if the queue is full)
     */
    ToolchainInstallState requestToolchainInstall(String toolName, String exactVersion,
                                                  Long requestingUserAccountId, Long sharedProjectId);

    /** This architecture's row for the version, if any. */
    Optional<ToolchainInstall> findToolchainInstall(String toolName, String exactVersion);

    /** Keeps the store cleaner away from a version a container just used. */
    void markToolchainInstallUsed(String toolName, String exactVersion);

    /** Startup: QUEUED/INSTALLING rows from a previous run → FAILED; old staging folders are deleted. */
    int failInterruptedToolchainInstalls();
}
