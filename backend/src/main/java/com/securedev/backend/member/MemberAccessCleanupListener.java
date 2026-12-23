package com.securedev.backend.member;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.preview.PreviewService;
import com.securedev.backend.terminal.TerminalSessionRegistry;
import com.securedev.backend.terminal.TerminalSessionTicketService;
import com.securedev.backend.terminal.WorkspaceContainerService;
import com.securedev.backend.workspace.WorkspaceAccessState;
import com.securedev.backend.workspace.WorkspaceService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;

/**
 * Feature O3 (O3-G4): removal and downgrades take effect at once. After the commit, each of the member's workspaces is
 * checked against what they may still do: no access → terminals and previews close, the container and its services
 * stop (the workspace stays on disk); read-only → terminals and previews close. Unused terminal tickets are dropped.
 * Failures are logged (fixed texts) and left to the idle reaper; access checks refuse everything anyway.
 */
@Component
public class MemberAccessCleanupListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(MemberAccessCleanupListener.class);
    static final String ACCESS_REMOVED_REASON = "Your access was removed";
    static final String READ_ONLY_REASON = "Your role no longer allows changing code";

    private final WorkspaceService workspaceService;
    private final TerminalSessionRegistry terminalSessionRegistry;
    private final TerminalSessionTicketService terminalSessionTicketService;
    private final PreviewService previewService;
    private final WorkspaceContainerService workspaceContainerService;
    private final CompanyContext companyContext;

    public MemberAccessCleanupListener(WorkspaceService workspaceService,
                                       TerminalSessionRegistry terminalSessionRegistry,
                                       TerminalSessionTicketService terminalSessionTicketService,
                                       PreviewService previewService,
                                       WorkspaceContainerService workspaceContainerService,
                                       CompanyContext companyContext) {
        this.workspaceService = workspaceService;
        this.terminalSessionRegistry = terminalSessionRegistry;
        this.terminalSessionTicketService = terminalSessionTicketService;
        this.previewService = previewService;
        this.workspaceContainerService = workspaceContainerService;
        this.companyContext = companyContext;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onMemberAccessChanged(MemberAccessChangedEvent memberAccessChangedEvent) {
        companyContext.runAs(memberAccessChangedEvent.companyId(), () -> applyAccess(memberAccessChangedEvent));
    }

    private void applyAccess(MemberAccessChangedEvent memberAccessChangedEvent) {
        boolean reduced = memberAccessChangedEvent.removed();
        for (WorkspaceAccessState workspace : workspaceService.listWorkspaceAccessOfUser(
                memberAccessChangedEvent.userAccountId())) {
            switch (workspace.access()) {
                case WRITE -> { }
                case READ_ONLY -> {
                    closeTerminalsAndPreviews(workspace.workspaceId(), READ_ONLY_REASON);
                    reduced = true;
                }
                case NONE -> {
                    closeTerminalsAndPreviews(workspace.workspaceId(), ACCESS_REMOVED_REASON);
                    stopContainer(workspace.workspaceId());
                    reduced = true;
                }
            }
        }
        if (reduced) {
            terminalSessionTicketService.discardTicketsOfUser(memberAccessChangedEvent.companyId(),
                    memberAccessChangedEvent.userAccountId());
        }
    }

    private void closeTerminalsAndPreviews(String workspaceId, String reason) {
        terminalSessionRegistry.closeWorkspaceTerminalSessions(workspaceId, CloseStatus.POLICY_VIOLATION.getCode(), reason);
        try {
            previewService.closeWorkspacePreviews(workspaceId, "access reduced");
        } catch (RuntimeException closeFailure) {
            LOGGER.warn("Previews of {} not closed cleanly ({})", workspaceId, closeFailure.getClass().getSimpleName());
        }
    }

    private void stopContainer(String workspaceId) {
        try {
            workspaceContainerService.stopWorkspaceContainer(workspaceId, "stopped (access removed)");
        } catch (RuntimeException stopFailure) {
            LOGGER.warn("Container of {} not stopped yet ({})", workspaceId, stopFailure.getClass().getSimpleName());
        }
    }
}
