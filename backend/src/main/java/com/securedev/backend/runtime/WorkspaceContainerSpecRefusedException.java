package com.securedev.backend.runtime;

/** A container request failed a safety check. The message is fixed text: never a host path. */
public class WorkspaceContainerSpecRefusedException extends RuntimeException {

    public WorkspaceContainerSpecRefusedException(String safeMessage) {
        super(safeMessage);
    }
}
