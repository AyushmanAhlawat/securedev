package com.securedev.backend.runtime;

/** C2 fix: Docker refused to start a command because the container is paused (SecureDev pauses it around host git). */
public class WorkspaceContainerPausedException extends WorkspaceContainerRuntimeException {

    public WorkspaceContainerPausedException() {
        super("Container is paused");
    }
}
