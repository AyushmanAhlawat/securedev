package com.securedev.backend.workspace;

import com.securedev.backend.workspace.dto.ChangedFileResponse;
import com.securedev.backend.workspace.dto.CommitRequest;
import com.securedev.backend.workspace.dto.CommitResponse;
import com.securedev.backend.workspace.dto.CreateBranchRequest;
import com.securedev.backend.workspace.dto.CreateBranchResponse;
import com.securedev.backend.workspace.dto.CreatePullRequestRequest;
import com.securedev.backend.workspace.dto.CreatePullRequestResponse;
import com.securedev.backend.workspace.dto.DiscardChangesRequest;
import com.securedev.backend.workspace.dto.DiscardChangesResponse;
import com.securedev.backend.workspace.dto.PushBranchRequest;
import com.securedev.backend.workspace.dto.PushResponse;
import com.securedev.backend.workspace.dto.WorkspaceDiffResponse;

import java.util.List;

/**
 * Getting a member's edits to GitHub: own branch → commit → push → pull request.
 * Every action checks: workspace is the caller's and READY (404/409), project access, the caller's
 * shared folder (403), and that the branch was created by the caller and is not the default branch (403).
 * There is deliberately no merge, approve or close: the owner reviews and merges on GitHub.
 *
 * @throws org.springframework.web.server.ResponseStatusException (all methods) 400/403/404/409/502 with safe messages
 */
public interface WorkspaceChangeService {

    /** Creates "securedev/&lt;login&gt;/&lt;name&gt;" from the default branch and checks it out. */
    CreateBranchResponse createBranch(Long actingUserAccountId, String workspaceId,
                                      CreateBranchRequest createBranchRequest);

    /** Uncommitted changes in the workspace. */
    List<ChangedFileResponse> listChangedFiles(Long actingUserAccountId, String workspaceId);

    /** Diff of uncommitted changes; relativePath null = all changes. */
    WorkspaceDiffResponse diff(Long actingUserAccountId, String workspaceId, String relativePath);

    /**
     * Throws away uncommitted changes of these paths (restored to HEAD, or removed if new). Only paths the caller
     * may see: their shared folder and their read-only build files. Under the workspace's git lock; audited with
     * the count only. Each path must have changes (400).
     */
    DiscardChangesResponse discardChanges(Long actingUserAccountId, String workspaceId,
                                          DiscardChangesRequest discardChangesRequest);

    /** Commits on the current branch, which must be the caller's own SecureDev branch. */
    CommitResponse commit(Long actingUserAccountId, String workspaceId, CommitRequest commitRequest);

    /** Pushes one of the caller's own branches (default: the current branch). Never forced. */
    PushResponse push(Long actingUserAccountId, String workspaceId, PushBranchRequest pushBranchRequest);

    /** Opens a PR from one of the caller's own pushed branches. */
    CreatePullRequestResponse createPullRequest(Long actingUserAccountId, String workspaceId,
                                                CreatePullRequestRequest createPullRequestRequest);
}
