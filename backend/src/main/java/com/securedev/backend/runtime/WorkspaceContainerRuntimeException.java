package com.securedev.backend.runtime;

/** A Docker call failed. The message is fixed text (Docker's own text can contain host paths). */
public class WorkspaceContainerRuntimeException extends RuntimeException {

    public WorkspaceContainerRuntimeException(String safeMessage) {
        super(safeMessage);
    }
}
