package com.securedev.backend.workspace;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Starts workspace preparation only after the CREATING row is committed (so the worker can see it),
 * and turns a full queue into FAILED instead of an error on the already-committed request.
 */
@Component
public class WorkspacePreparationEventListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(WorkspacePreparationEventListener.class);

    private final WorkspacePreparationService workspacePreparationService;
    private final WorkspaceGitStoreMigration workspaceGitStoreMigration;

    public WorkspacePreparationEventListener(WorkspacePreparationService workspacePreparationService,
                                             WorkspaceGitStoreMigration workspaceGitStoreMigration) {
        this.workspacePreparationService = workspacePreparationService;
        this.workspaceGitStoreMigration = workspaceGitStoreMigration;
    }

    /** Hands the work to the bounded background pool; returns immediately. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onWorkspacePreparationRequested(WorkspacePreparationRequestedEvent workspacePreparationRequestedEvent) {
        try {
            workspacePreparationService.prepareWorkspace(workspacePreparationRequestedEvent);
        } catch (TaskRejectedException queueFullException) {
            LOGGER.warn("Workspace preparation queue is full; workspace {} marked FAILED",
                    workspacePreparationRequestedEvent.workspaceId());
            workspacePreparationService.markWorkspacePreparationFailed(workspacePreparationRequestedEvent.workspaceId());
        }
    }

    /**
     * Workspaces left CREATING by a previous run will never finish: mark them FAILED so they can be retried.
     * Then move READY workspaces from before Feature H to the new git store layout.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        int failedWorkspaceCount = workspacePreparationService.failInterruptedWorkspacePreparations();
        if (failedWorkspaceCount > 0) {
            LOGGER.info("Marked {} interrupted workspace preparation(s) as FAILED", failedWorkspaceCount);
        }
        workspaceGitStoreMigration.migrateLegacyWorkspaces();
        workspaceGitStoreMigration.excludeDependencyFoldersInExistingWorkspaces();
    }
}
