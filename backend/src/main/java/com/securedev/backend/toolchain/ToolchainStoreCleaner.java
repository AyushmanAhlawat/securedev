package com.securedev.backend.toolchain;

/**
 * Deletes toolchain versions no project needs any more. A version confirmed by ANY project is never deleted.
 */
public interface ToolchainStoreCleaner {

    /**
     * Daily: for this CPU architecture, deletes each version (folder + row) that no project has confirmed and
     * that nobody used for the cleanup age (30 days). Folders are deleted only when strictly inside the store.
     *
     * @return the number of versions deleted
     */
    int deleteUnusedToolchains();
}
