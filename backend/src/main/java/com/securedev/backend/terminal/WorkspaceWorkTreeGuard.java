package com.securedev.backend.terminal;

import com.securedev.backend.runtime.WorkspaceContainerPausedException;

import java.util.Collection;
import java.util.function.Supplier;

/**
 * Feature C2 (G3): the backend's host-side work on a work tree never races the workspace's terminal. While git runs
 * on the host, the workspace container is paused (no process in it can swap a folder for a link) and the given paths
 * are checked to have no link among their folders. Container starts and file-helper runs take the same per-workspace
 * lock, so none of them happens while the container is paused for git.
 */
public interface WorkspaceWorkTreeGuard {

    String LINK_IN_PATH_MESSAGE = "This path goes through a link; edit it in the terminal";

    /**
     * Pauses the running workspace container (if any), checks every folder of each path with lstat (400
     * {@link #LINK_IN_PATH_MESSAGE} on a link), runs the host work, then ALWAYS lets the container continue.
     *
     * @param checkedRelativePaths workspace-relative paths git will read or write (may be empty); "folder/" checks the
     *                             folder itself too
     */
    <T> T whileContainerPaused(String workspaceId, Collection<String> checkedRelativePaths, Supplier<T> hostWork);

    /** Container start and file-helper runs: never while the container is paused for git. */
    <T> T withWorkTreeLock(String workspaceId, Supplier<T> work);

    /** How often a command is started again when a git pause began just before it. */
    int MAX_PAUSED_STARTS = 20;

    /**
     * C2 fix, for commands that run long (setup) or often (preview probe): waits until a git pause in progress ends,
     * then starts the command OUTSIDE the lock (a long command never holds up git; one already running is only
     * frozen during a pause). If a pause began in between, Docker refuses the start and it is tried again.
     */
    default <T> T runWhenNotPaused(String workspaceId, Supplier<T> command) {
        for (int start = 1; ; start++) {
            withWorkTreeLock(workspaceId, () -> null);
            try {
                return command.get();
            } catch (WorkspaceContainerPausedException pausedMeanwhile) {
                if (start >= MAX_PAUSED_STARTS) {
                    throw pausedMeanwhile;
                }
            }
        }
    }
}
