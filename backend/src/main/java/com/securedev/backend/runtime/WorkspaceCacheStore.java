package com.securedev.backend.runtime;

/**
 * The private per-workspace caches mounted at /home/dev/.cache (npm/pnpm/cargo caches and build output).
 * SENSITIVE: they hold code built from the workspace, so they go when the workspace goes.
 */
public interface WorkspaceCacheStore {

    /**
     * Deletes &lt;cache root&gt;/&lt;workspaceId&gt; if it exists. Refuses (logs, never throws) an invalid id or a folder
     * whose real path is not strictly inside the cache root; links are removed, never followed.
     *
     * @return true if a folder was deleted
     */
    boolean deleteWorkspaceCache(String workspaceId);

    /**
     * Writes &lt;cache&gt;/cargo/config.toml (CARGO_HOME in the container): crates.io is replaced by the package
     * gateway's sparse index. Call ONLY while the container is not running. A link at cargo/ or config.toml is
     * removed, never followed. Refusals are logged (no paths) and never thrown.
     *
     * @return true if written
     */
    boolean writeCargoPackageSource(String workspaceId);
}
