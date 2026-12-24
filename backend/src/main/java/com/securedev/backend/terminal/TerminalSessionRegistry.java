package com.securedev.backend.terminal;

import java.time.Instant;
import java.util.Optional;

/** The open terminals of this server (in memory). Enforces the per-workspace limit. */
public interface TerminalSessionRegistry {

    /** Empty if the workspace already has the maximum number of open terminals. */
    Optional<ActiveTerminalSession> tryOpenTerminalSession(String terminalSessionId, TerminalTicketGrant terminalTicketGrant,
                                                           TerminalSessionCloser terminalSessionCloser);

    void recordTerminalInput(String terminalSessionId, int byteCount);

    void recordTerminalOutput(String terminalSessionId, int byteCount);

    /** Forgets the session. @return it (with its final byte counts), or empty if it was not open */
    Optional<ActiveTerminalSession> forgetTerminalSession(String terminalSessionId);

    boolean hasOpenTerminalSessions(String workspaceId);

    /** Closes every terminal of the workspace (their close handlers then forget them). @return how many */
    int closeWorkspaceTerminalSessions(String workspaceId, int closeCode, String safeReason);

    int closeProjectTerminalSessions(Long sharedProjectId, int closeCode, String safeReason);

    /** Closes terminals with no input or output since the cutoff. @return how many */
    int closeTerminalSessionsIdleSince(Instant idleCutoff, int closeCode, String safeReason);

    /** J1: whether this workspace already has its maximum of terminals (else a refusal was the user's own cap). */
    boolean workspaceAtTerminalLimit(String workspaceId);
}
