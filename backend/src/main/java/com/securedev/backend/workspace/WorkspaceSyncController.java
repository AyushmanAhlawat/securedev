package com.securedev.backend.workspace;

import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.workspace.dto.WorkspaceSyncStatusResponse;
import com.securedev.backend.workspace.dto.WorkspaceUpdateResponse;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** How far a workspace is behind the default branch, and taking those commits in. */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
public class WorkspaceSyncController {

    private final WorkspaceSyncService workspaceSyncService;
    private final CurrentUserProvider currentUserProvider;

    public WorkspaceSyncController(WorkspaceSyncService workspaceSyncService,
                                   CurrentUserProvider currentUserProvider) {
        this.workspaceSyncService = workspaceSyncService;
        this.currentUserProvider = currentUserProvider;
    }

    /** GET …/sync-status → commits behind and counts (never file names). */
    @GetMapping("/sync-status")
    public ResponseEntity<WorkspaceSyncStatusResponse> getWorkspaceSyncStatus(@PathVariable String workspaceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(workspaceSyncService
                .getWorkspaceSyncStatus(currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }

    /** POST …/update-from-default-branch → 200 {outcome, newHeadSha}; 409 dirty or conflict (nothing changed). */
    @PostMapping("/update-from-default-branch")
    public WorkspaceUpdateResponse updateFromDefaultBranch(@PathVariable String workspaceId) {
        return workspaceSyncService.updateFromDefaultBranch(currentUserProvider.getCurrentUserAccountId(), workspaceId);
    }
}
