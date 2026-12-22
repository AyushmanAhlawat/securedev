package com.securedev.backend.toolchain;

import java.nio.file.Path;

/**
 * Where toolchains live. Host paths are INTERNAL: never logged or sent to the browser.
 * Layout: &lt;store root&gt;/&lt;arch folder&gt;/&lt;tool&gt;/&lt;exact version&gt;; installs are staged in
 * &lt;store root&gt;/.staging-&lt;arch folder&gt;/ and moved in atomically.
 */
public interface ToolchainStoreLocator {

    /** "linux-arm64" or "linux-amd64", from the architecture Docker reports. */
    String architectureFolder();

    /** This architecture's store: mounted read-only at /opt/securedev/toolchains. */
    Path architectureStoreDirectory();

    /** Final folder of one installed version. */
    Path installDirectoryOf(String toolName, String exactVersion);

    /** Parent of this architecture's temporary install folders (same disk as the store, so moves are atomic). */
    Path stagingRootDirectory();

    /** Container path of a version's bin folder, e.g. "/opt/securedev/toolchains/node/22.24.0/bin". */
    String containerBinDirectoryOf(String toolName, String exactVersion, String binRelativePath);

    /** True if the path is strictly inside this architecture's store (real path, symlinks resolved). */
    boolean isInsideArchitectureStore(Path path);
}
