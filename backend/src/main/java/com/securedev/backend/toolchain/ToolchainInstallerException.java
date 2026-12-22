package com.securedev.backend.toolchain;

/** A mise run failed or printed something unexpected. Fixed message: never mise's own output. */
public class ToolchainInstallerException extends RuntimeException {

    public ToolchainInstallerException(String safeMessage) {
        super(safeMessage);
    }
}
