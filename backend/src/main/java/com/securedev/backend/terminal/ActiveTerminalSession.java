package com.securedev.backend.terminal;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** One open terminal: who, where, since when, and byte counts only (never content). */
public final class ActiveTerminalSession {

    private final String terminalSessionId;
    private final TerminalTicketGrant terminalTicketGrant;
    private final Instant openedAt;
    private final TerminalSessionCloser terminalSessionCloser;
    private final AtomicLong bytesIn = new AtomicLong();
    private final AtomicLong bytesOut = new AtomicLong();
    private final AtomicReference<Instant> lastActivityAt;

    ActiveTerminalSession(String terminalSessionId, TerminalTicketGrant terminalTicketGrant, Instant openedAt,
                          TerminalSessionCloser terminalSessionCloser) {
        this.terminalSessionId = terminalSessionId;
        this.terminalTicketGrant = terminalTicketGrant;
        this.openedAt = openedAt;
        this.terminalSessionCloser = terminalSessionCloser;
        this.lastActivityAt = new AtomicReference<>(openedAt);
    }

    void recordInput(int byteCount, Instant at) {
        bytesIn.addAndGet(byteCount);
        lastActivityAt.set(at);
    }

    void recordOutput(int byteCount, Instant at) {
        bytesOut.addAndGet(byteCount);
        lastActivityAt.set(at);
    }

    public String terminalSessionId() { return terminalSessionId; }
    public TerminalTicketGrant terminalTicketGrant() { return terminalTicketGrant; }
    public Instant openedAt() { return openedAt; }
    public long bytesIn() { return bytesIn.get(); }
    public long bytesOut() { return bytesOut.get(); }
    public Instant lastActivityAt() { return lastActivityAt.get(); }
    TerminalSessionCloser terminalSessionCloser() { return terminalSessionCloser; }
}
