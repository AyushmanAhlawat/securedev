package com.securedev.backend.terminal;

import com.securedev.backend.runtime.WorkspaceShellSession;

import java.io.ByteArrayOutputStream;
import java.time.Duration;

/**
 * Holds a terminal's input until the shell is READY, then passes it through in order. A browser may type (or a
 * client may send a whole command) before the container and bash are up: input written to a TTY before bash
 * has set it up can be discarded by bash, so it is buffered (bounded) instead.
 * Ready = the shell printed its first output (normally the prompt) and then stayed quiet for a moment, or a
 * fallback timeout after the shell was attached. Never logs the bytes.
 */
final class TerminalInputGate {

    /** After the first output, wait this long: login scripts may print before bash's line editor is set up. */
    static final Duration SETTLE_DELAY = Duration.ofMillis(200);
    /** A shell that prints nothing at all still gets its input after this. */
    static final Duration FALLBACK_DELAY = Duration.ofMillis(1500);

    private final int maxPendingBytes;
    private final ByteArrayOutputStream pendingInput = new ByteArrayOutputStream();
    private WorkspaceShellSession workspaceShellSession;
    private boolean outputSeen;
    private boolean ready;
    private boolean closed;

    TerminalInputGate(int maxPendingBytes) {
        this.maxPendingBytes = maxPendingBytes;
    }

    /**
     * @return false if the input does not fit the pending buffer (the caller closes the terminal)
     */
    synchronized boolean offerInput(byte[] inputBytes) {
        if (closed) {
            return true;
        }
        if (ready) {
            workspaceShellSession.writeInput(inputBytes);
            return true;
        }
        if (pendingInput.size() + inputBytes.length > maxPendingBytes) {
            return false;
        }
        pendingInput.writeBytes(inputBytes);
        return true;
    }

    /** The shell exists: start the fallback timer (and the settle timer if it already printed). */
    void attachShell(WorkspaceShellSession attachedShellSession) {
        boolean alreadyPrinted;
        synchronized (this) {
            this.workspaceShellSession = attachedShellSession;
            alreadyPrinted = outputSeen;
        }
        openAfter(FALLBACK_DELAY);
        if (alreadyPrinted) {
            openAfter(SETTLE_DELAY);
        }
    }

    /** Called for every output chunk; only the first one matters. */
    void onShellOutput() {
        boolean firstOutputWithShell;
        synchronized (this) {
            if (outputSeen) {
                return;
            }
            outputSeen = true;
            firstOutputWithShell = workspaceShellSession != null;
        }
        if (firstOutputWithShell) {
            openAfter(SETTLE_DELAY);
        }
    }

    synchronized void close() {
        closed = true;
        pendingInput.reset();
    }

    synchronized boolean isReady() {
        return ready;
    }

    private void openAfter(Duration delay) {
        Thread.ofVirtual().name("terminal-input-gate").start(() -> {
            try {
                Thread.sleep(delay);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            open();
        });
    }

    /** Flushes what was typed so far, in order, then passes input straight through. */
    private synchronized void open() {
        if (ready || closed || workspaceShellSession == null) {
            return;
        }
        ready = true;
        if (pendingInput.size() > 0) {
            workspaceShellSession.writeInput(pendingInput.toByteArray());
            pendingInput.reset();
        }
    }
}
