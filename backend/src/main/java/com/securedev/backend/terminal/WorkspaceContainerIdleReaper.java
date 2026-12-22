package com.securedev.backend.terminal;

/**
 * Every minute: closes idle terminals, stops containers that had no terminal and no activity for the idle
 * timeout, records containers removed outside SecureDev, and removes labelled containers whose workspace no
 * longer exists. Containers without the
 * managed-by=securedev label are never touched.
 */
public interface WorkspaceContainerIdleReaper {

    /** @return what was done (for logs and tests) */
    IdleReapResult reapIdleWorkspaceContainers();

    record IdleReapResult(int closedTerminalCount, int stoppedContainerCount, int removedOrphanCount,
                          int removedOrphanNetworkCount,
                          int removedOutsideCount) {
    }
}
