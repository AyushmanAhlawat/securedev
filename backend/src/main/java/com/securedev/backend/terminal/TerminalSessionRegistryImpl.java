package com.securedev.backend.terminal;

import com.securedev.backend.runtime.WorkspaceRuntimeProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

@Component
public class TerminalSessionRegistryImpl implements TerminalSessionRegistry {

    private static final Logger LOGGER = LoggerFactory.getLogger(TerminalSessionRegistryImpl.class);

    private final int maxTerminalsPerWorkspace;
    /** J1: across all of a user's workspaces; 0 = no cap. */
    private final int maxTerminalsPerUser;
    private final Map<String, ActiveTerminalSession> activeTerminalSessionsById = new ConcurrentHashMap<>();

    public TerminalSessionRegistryImpl(WorkspaceRuntimeProperties workspaceRuntimeProperties) {
        this(workspaceRuntimeProperties, UserLimitsProperties.none());
    }

    @org.springframework.beans.factory.annotation.Autowired
    public TerminalSessionRegistryImpl(WorkspaceRuntimeProperties workspaceRuntimeProperties,
                                       UserLimitsProperties userLimitsProperties) {
        this.maxTerminalsPerWorkspace = workspaceRuntimeProperties.maxTerminalsPerWorkspace();
        this.maxTerminalsPerUser = userLimitsProperties.maxTerminalsPerUser();
    }

    /** Synchronized: the count check and the insert must be one step, or two tabs could both get the 3rd slot. */
    @Override
    public synchronized Optional<ActiveTerminalSession> tryOpenTerminalSession(String terminalSessionId,
                                                                               TerminalTicketGrant terminalTicketGrant,
                                                                               TerminalSessionCloser terminalSessionCloser) {
        long openInWorkspace = activeTerminalSessionsById.values().stream()
                .filter(inWorkspace(terminalTicketGrant.workspaceId()))
                .count();
        if (openInWorkspace >= maxTerminalsPerWorkspace) {
            return Optional.empty();
        }
        long openForUser = activeTerminalSessionsById.values().stream()
                .filter(open -> open.terminalTicketGrant().companyId().equals(terminalTicketGrant.companyId())
                        && open.terminalTicketGrant().userAccountId().equals(terminalTicketGrant.userAccountId()))
                .count();
        if (maxTerminalsPerUser > 0 && openForUser >= maxTerminalsPerUser) {
            return Optional.empty();
        }
        ActiveTerminalSession activeTerminalSession = new ActiveTerminalSession(terminalSessionId, terminalTicketGrant,
                Instant.now(), terminalSessionCloser);
        activeTerminalSessionsById.put(terminalSessionId, activeTerminalSession);
        return Optional.of(activeTerminalSession);
    }

    @Override
    public void recordTerminalInput(String terminalSessionId, int byteCount) {
        ActiveTerminalSession activeTerminalSession = activeTerminalSessionsById.get(terminalSessionId);
        if (activeTerminalSession != null) {
            activeTerminalSession.recordInput(byteCount, Instant.now());
        }
    }

    @Override
    public void recordTerminalOutput(String terminalSessionId, int byteCount) {
        ActiveTerminalSession activeTerminalSession = activeTerminalSessionsById.get(terminalSessionId);
        if (activeTerminalSession != null) {
            activeTerminalSession.recordOutput(byteCount, Instant.now());
        }
    }

    @Override
    public Optional<ActiveTerminalSession> forgetTerminalSession(String terminalSessionId) {
        return Optional.ofNullable(activeTerminalSessionsById.remove(terminalSessionId));
    }

    @Override
    public boolean hasOpenTerminalSessions(String workspaceId) {
        return activeTerminalSessionsById.values().stream().anyMatch(inWorkspace(workspaceId));
    }

    @Override
    public int closeWorkspaceTerminalSessions(String workspaceId, int closeCode, String safeReason) {
        return closeMatching(inWorkspace(workspaceId), closeCode, safeReason);
    }

    @Override
    public int closeProjectTerminalSessions(Long sharedProjectId, int closeCode, String safeReason) {
        return closeMatching(activeTerminalSession ->
                sharedProjectId.equals(activeTerminalSession.terminalTicketGrant().sharedProjectId()), closeCode, safeReason);
    }

    @Override
    public int closeTerminalSessionsIdleSince(Instant idleCutoff, int closeCode, String safeReason) {
        return closeMatching(activeTerminalSession -> activeTerminalSession.lastActivityAt().isBefore(idleCutoff),
                closeCode, safeReason);
    }

    private int closeMatching(Predicate<ActiveTerminalSession> shouldClose, int closeCode, String safeReason) {
        List<ActiveTerminalSession> sessionsToClose = activeTerminalSessionsById.values().stream()
                .filter(shouldClose)
                .toList();
        for (ActiveTerminalSession sessionToClose : sessionsToClose) {
            try {
                sessionToClose.terminalSessionCloser().closeTerminal(closeCode, safeReason);
            } catch (RuntimeException closeFailure) {
                LOGGER.warn("Terminal {} did not close cleanly ({})", sessionToClose.terminalSessionId(),
                        closeFailure.getClass().getSimpleName());
                activeTerminalSessionsById.remove(sessionToClose.terminalSessionId());
            }
        }
        return sessionsToClose.size();
    }

    @Override
    public boolean workspaceAtTerminalLimit(String workspaceId) {
        return activeTerminalSessionsById.values().stream().filter(inWorkspace(workspaceId)).count() >= maxTerminalsPerWorkspace;
    }

    private static Predicate<ActiveTerminalSession> inWorkspace(String workspaceId) {
        return activeTerminalSession -> workspaceId.equals(activeTerminalSession.terminalTicketGrant().workspaceId());
    }
}
