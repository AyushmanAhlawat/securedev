package com.securedev.backend.runtime;

/** One interactive bash (with a TTY) inside a workspace container. */
public interface WorkspaceShellSession extends AutoCloseable {

    /** Sends keystrokes / pasted bytes to the shell. Ignored once closed. */
    void writeInput(byte[] inputBytes);

    void resize(int columns, int rows);

    boolean isOpen();

    /** Ends the shell's input and stream. Safe to call more than once. */
    @Override
    void close();
}
