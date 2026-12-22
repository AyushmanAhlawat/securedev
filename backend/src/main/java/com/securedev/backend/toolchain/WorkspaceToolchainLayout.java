package com.securedev.backend.toolchain;

import java.nio.file.Path;
import java.util.List;

/**
 * What a workspace container needs from the toolchain store. INTERNAL (host path).
 *
 * @param architectureStoreDirectory mounted read-only at /opt/securedev/toolchains
 * @param containerBinDirectories    put first on PATH, e.g. "/opt/securedev/toolchains/node/22.24.0/bin"
 * @param tauriImage                 rust confirmed AND the owner enabled the Tauri image
 */
public record WorkspaceToolchainLayout(Path architectureStoreDirectory, List<String> containerBinDirectories,
                                       boolean tauriImage) {

    public WorkspaceToolchainLayout {
        containerBinDirectories = List.copyOf(containerBinDirectories);
    }

    @Override
    public String toString() {
        return "WorkspaceToolchainLayout" + containerBinDirectories + (tauriImage ? " tauri" : "");
    }
}
