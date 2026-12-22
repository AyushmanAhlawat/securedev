package com.securedev.backend.toolchain;

/** The whole file was refused. Fixed message: never file content. */
public class MiseToolsFileRejectedException extends RuntimeException {

    public MiseToolsFileRejectedException(String safeMessage) {
        super(safeMessage);
    }
}
