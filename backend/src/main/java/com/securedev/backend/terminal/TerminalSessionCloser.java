package com.securedev.backend.terminal;

/** Closes one open terminal (its WebSocket) with a close code and a fixed, safe reason. */
@FunctionalInterface
public interface TerminalSessionCloser {

    void closeTerminal(int closeCode, String safeReason);
}
