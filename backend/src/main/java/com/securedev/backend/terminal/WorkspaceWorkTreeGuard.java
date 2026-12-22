package com.securedev.backend.terminal;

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
}
