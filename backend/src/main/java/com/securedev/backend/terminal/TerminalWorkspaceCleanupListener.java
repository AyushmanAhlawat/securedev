package com.securedev.backend.terminal;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.project.SharedProjectDisabledEvent;
import com.securedev.backend.projectservices.WorkspaceServicesRunner;
import com.securedev.backend.runtime.WorkspaceCacheStore;
import com.securedev.backend.runtime.WorkspaceContainerRuntimeException;
import com.securedev.backend.workspace.WorkspaceDeletedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.CloseStatus;

/**
 * A deleted workspace or a disabled project loses its terminals and containers right away. Failures are logged
 * (fixed texts) and left to the idle reaper, never thrown back into the deletion/disable.
 */
@Component
public class TerminalWorkspaceCleanupListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(TerminalWorkspaceCleanupListener.class);
    static final String WORKSPACE_DELETED_REASON = "Workspace deleted";
    static final String PROJECT_DISABLED_REASON = "Project access removed";

    private final TerminalSessionRegistry terminalSessionRegistry;
    private final WorkspaceContainerService workspaceContainerService;
    private final WorkspaceCacheStore workspaceCacheStore;
    private final WorkspaceServicesRunner workspaceServicesRunner;
    private final CompanyContext companyContext;

    public TerminalWorkspaceCleanupListener(TerminalSessionRegistry terminalSessionRegistry,
                                            WorkspaceContainerService workspaceContainerService,
                                            WorkspaceCacheStore workspaceCacheStore,
                                            WorkspaceServicesRunner workspaceServicesRunner,
                                            CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.terminalSessionRegistry = terminalSessionRegistry;
        this.workspaceContainerService = workspaceContainerService;
        this.workspaceCacheStore = workspaceCacheStore;
        this.workspaceServicesRunner = workspaceServicesRunner;
    }

    /** Published from the deletion's own after-commit step, so a plain listener runs after the commit. */
    @EventListener
    public void onWorkspaceDeleted(WorkspaceDeletedEvent workspaceDeletedEvent) {
        terminalSessionRegistry.closeWorkspaceTerminalSessions(workspaceDeletedEvent.workspaceId(),
                CloseStatus.POLICY_VIOLATION.getCode(), WORKSPACE_DELETED_REASON);
        try {
            workspaceContainerService.removeWorkspaceContainer(workspaceDeletedEvent.workspaceId(), "removed (workspace deleted)");
        } catch (WorkspaceContainerRuntimeException removeFailure) {
            LOGGER.warn("Container of deleted workspace {} not removed yet: {}", workspaceDeletedEvent.workspaceId(),
                    removeFailure.getMessage());
        } finally {
            // Sensitive (build output, package caches): deleted even if Docker failed; the reaper removes the container.
            workspaceCacheStore.deleteWorkspaceCache(workspaceDeletedEvent.workspaceId());
            // Dev databases of the workspace (I3): deleted with it, even if Docker failed.
            workspaceServicesRunner.deleteWorkspaceServiceData(workspaceDeletedEvent.workspaceId());
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onSharedProjectDisabled(SharedProjectDisabledEvent sharedProjectDisabledEvent) {
        // Sent by webhooks after their commit: no session, so the clean-up runs in the event's company.
        companyContext.runAs(sharedProjectDisabledEvent.companyId(), () -> closeDisabledProject(sharedProjectDisabledEvent));
    }

    private void closeDisabledProject(SharedProjectDisabledEvent sharedProjectDisabledEvent) {
        terminalSessionRegistry.closeProjectTerminalSessions(sharedProjectDisabledEvent.sharedProjectId(),
                CloseStatus.POLICY_VIOLATION.getCode(), PROJECT_DISABLED_REASON);
        try {
            workspaceContainerService.removeProjectWorkspaceContainers(sharedProjectDisabledEvent.sharedProjectId(),
                    "removed (project access removed)");
        } catch (WorkspaceContainerRuntimeException removeFailure) {
            LOGGER.warn("Containers of disabled project {} not removed yet: {}",
                    sharedProjectDisabledEvent.sharedProjectId(), removeFailure.getMessage());
        }
    }
}
