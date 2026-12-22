package com.securedev.backend.toolchain;

import java.nio.file.Path;

/**
 * Runs mise ONLY in the short-lived installer container (decision 10): never in a repo, never in a
 * member's container. Arguments are validated tool names and versions, never repo text.
 */
public interface MiseInstallerRunner {

    /**
     * "node" + "22" → "22.24.0"; "rust" + "stable" → newest stable. Needs the network (installer container).
     *
     * @throws ToolchainInstallerException if mise fails or does not print one exact version
     */
    String resolveExactVersion(String toolName, String requestedVersion);

    /**
     * "mise install tool@version" with MISE_DATA_DIR = the staging folder; the result lands in
     * &lt;staging&gt;/installs/&lt;tool&gt;/&lt;version&gt;.
     *
     * @throws ToolchainInstallerException if mise exits with an error
     */
    void installIntoStaging(String toolName, String exactVersion, Path stagingDirectory);

    /**
     * After a successful install: the self-contained folder to move into the store, with the parts SecureDev
     * never serves removed (rust's offline HTML docs, ~900 MB, only reachable through rustup).
     * node/pnpm/yarn: &lt;staging&gt;/installs/&lt;tool&gt;/&lt;version&gt;; rust: rustup's toolchain folder
     * &lt;staging&gt;/rustup/toolchains/&lt;version&gt;-&lt;target&gt; (mise's own rust folder is only a link to rustup's proxies).
     *
     * @throws ToolchainInstallerException if the folder is missing or ambiguous
     */
    Path finishInstalledVersionDirectory(String toolName, String exactVersion, Path stagingDirectory)
            throws java.io.IOException;
}
