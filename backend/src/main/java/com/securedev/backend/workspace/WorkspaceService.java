package com.securedev.backend.workspace;

import com.securedev.backend.workspace.dto.WorkspaceResponse;

import java.util.Optional;

/**
 * Workspaces: one per user per shared project.
 */
public interface WorkspaceService {

    /**
     * Returns the caller's workspace for this project. On first use (or after FAILED) it is saved as
     * CREATING and prepared in the background; the client polls {@link #getWorkspace} until READY/FAILED.
     *
     * @throws org.springframework.web.server.ResponseStatusException
     *         404 no access to the project; 409 project not connected through the GitHub App
     */
    WorkspaceResponse openWorkspace(Long actingUserAccountId, Long sharedProjectId);

    /**
     * @throws org.springframework.web.server.ResponseStatusException
     *         404 if missing, not the caller's, or the caller's access was removed
     */
    WorkspaceResponse getWorkspace(Long actingUserAccountId, String workspaceId);

    /** Internal (no access check): does a workspace row with this id exist? E.g. for orphaned containers. */
    boolean existsWorkspace(String workspaceId);

    /** Internal (no access check): the workspace's project and user, if the workspace exists. */
    Optional<WorkspaceOwnership> findWorkspaceOwnership(String workspaceId);

    /** Used by the file module before every file operation. Same 404 rules as getWorkspace. */
    WorkspaceAccessContext requireWorkspaceAccess(Long actingUserAccountId, String workspaceId);

    /** Feature O3: does this member have a workspace (any status) in this project? */
    boolean hasWorkspaceInProject(Long sharedProjectId, Long userAccountId);

    /** Feature O3 (O3-G4): each workspace of this member and what they may still do there. */
    java.util.List<WorkspaceAccessState> listWorkspaceAccessOfUser(Long userAccountId);
}
