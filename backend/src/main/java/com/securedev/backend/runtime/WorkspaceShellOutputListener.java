package com.securedev.backend.runtime;

/**
 * Receives what the shell prints. Called on a Docker stream thread, which docker-java may interrupt: do not do
 * blocking network writes on it (hand them to another thread). Never log the bytes.
 */
public interface WorkspaceShellOutputListener {

    void onShellOutput(byte[] outputBytes);

    /** Called once, when the shell exits or the stream breaks. */
    void onShellClosed();
}
