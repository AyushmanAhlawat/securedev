package com.securedev.backend.preview;

import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.project.SharedProjectDisabledEvent;
import com.securedev.backend.terminal.WorkspaceContainerEndedEvent;
import com.securedev.backend.workspace.WorkspaceDeletedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Previews end with the owner's switch, a disabled project or a deleted workspace. */
@Component
public class PreviewCleanupListener {

    static final String PROJECT_DISABLED_REASON = "project access removed";
    static final String WORKSPACE_DELETED_REASON = "workspace deleted";

    private final PreviewService previewService;
    private final CompanyContext companyContext;

    public PreviewCleanupListener(PreviewService previewService, CompanyContext companyContext) {
        this.companyContext = companyContext;
        this.previewService = previewService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onPreviewSettingChanged(ProjectPreviewSettingChangedEvent projectPreviewSettingChangedEvent) {
        previewService.onPreviewSettingChanged(projectPreviewSettingChangedEvent.sharedProjectId(),
                projectPreviewSettingChangedEvent.previewEnabled());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onSharedProjectDisabled(SharedProjectDisabledEvent sharedProjectDisabledEvent) {
        companyContext.runAs(sharedProjectDisabledEvent.companyId(), () ->
                previewService.closeProjectPreviews(sharedProjectDisabledEvent.sharedProjectId(), PROJECT_DISABLED_REASON));
    }

    /**
     * Stopped (idle reaper, user), removed or replaced (new address, env or image change): its previews end and the
     * gateway leaves the workspace network BEFORE the container and the network go (synchronous event).
     */
    @EventListener
    public void onWorkspaceContainerEnded(WorkspaceContainerEndedEvent workspaceContainerEndedEvent) {
        try {
            previewService.closeWorkspacePreviews(workspaceContainerEndedEvent.workspaceId(),
                    workspaceContainerEndedEvent.safeReason());
        } catch (RuntimeException closeFailure) {
            // Never blocks the stop/removal; the preview cannot reach a gone container anyway.
            org.slf4j.LoggerFactory.getLogger(PreviewCleanupListener.class)
                    .warn("Previews of {} not closed cleanly ({})", workspaceContainerEndedEvent.workspaceId(),
                            closeFailure.getClass().getSimpleName());
        }
    }

    /** Published from the deletion's own after-commit step, so a plain listener runs after the commit. */
    @EventListener
    public void onWorkspaceDeleted(WorkspaceDeletedEvent workspaceDeletedEvent) {
        previewService.closeWorkspacePreviews(workspaceDeletedEvent.workspaceId(), WORKSPACE_DELETED_REASON);
    }
}
