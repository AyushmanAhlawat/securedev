package com.securedev.backend.workspace;

import com.securedev.backend.user.CurrentUserProvider;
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
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Own branch → commit → push → pull request. Members can only RAISE a PR:
 * there is deliberately no merge, approve or close endpoint (the owner does that on GitHub).
 */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}")
public class WorkspaceChangeController {

    private final WorkspaceChangeService workspaceChangeService;
    private final CurrentUserProvider currentUserProvider;

    public WorkspaceChangeController(WorkspaceChangeService workspaceChangeService,
                                     CurrentUserProvider currentUserProvider) {
        this.workspaceChangeService = workspaceChangeService;
        this.currentUserProvider = currentUserProvider;
    }

    /** POST …/branches {"name":"fix-login"} → creates and checks out securedev/&lt;login&gt;/fix-login. */
    @PostMapping("/branches")
    public ResponseEntity<CreateBranchResponse> createBranch(@PathVariable String workspaceId,
                                                             @RequestBody CreateBranchRequest createBranchRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(workspaceChangeService.createBranch(
                currentUserProvider.getCurrentUserAccountId(), workspaceId, createBranchRequest));
    }

    /** GET …/changes → uncommitted changes. */
    @GetMapping("/changes")
    public ResponseEntity<List<ChangedFileResponse>> listChangedFiles(@PathVariable String workspaceId) {
        return ResponseEntity.ok(workspaceChangeService.listChangedFiles(
                currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }

    /** POST …/changes/discard {"paths":[...]} → restore to the last commit (or remove new files). */
    @PostMapping("/changes/discard")
    public DiscardChangesResponse discardChanges(@PathVariable String workspaceId,
                                                 @Valid @RequestBody DiscardChangesRequest discardChangesRequest) {
        return workspaceChangeService.discardChanges(
                currentUserProvider.getCurrentUserAccountId(), workspaceId, discardChangesRequest);
    }

    /** GET …/diff?path=src/App.java (path optional) → unified diff of uncommitted changes. */
    @GetMapping("/diff")
    public ResponseEntity<WorkspaceDiffResponse> diff(@PathVariable String workspaceId,
                                                      @RequestParam(name = "path", required = false) String relativePath) {
        return ResponseEntity.ok(workspaceChangeService.diff(
                currentUserProvider.getCurrentUserAccountId(), workspaceId, relativePath));
    }

    /** POST …/commits {"message":"...","paths":[...]} → commit on the current (own) branch. */
    @PostMapping("/commits")
    public ResponseEntity<CommitResponse> commit(@PathVariable String workspaceId,
                                                 @RequestBody CommitRequest commitRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(workspaceChangeService.commit(
                currentUserProvider.getCurrentUserAccountId(), workspaceId, commitRequest));
    }

    /** POST …/push {"branchName":"..."} (body optional) → push an own branch to GitHub. */
    @PostMapping("/push")
    public ResponseEntity<PushResponse> push(@PathVariable String workspaceId,
                                             @RequestBody(required = false) PushBranchRequest pushBranchRequest) {
        return ResponseEntity.ok(workspaceChangeService.push(
                currentUserProvider.getCurrentUserAccountId(), workspaceId, pushBranchRequest));
    }

    /** POST …/pull-requests {"title":"...","body":"...","branchName":"...","baseBranchName":"..."} → open a PR. */
    @PostMapping("/pull-requests")
    public ResponseEntity<CreatePullRequestResponse> createPullRequest(
            @PathVariable String workspaceId,
            @RequestBody CreatePullRequestRequest createPullRequestRequest) {
        return ResponseEntity.status(HttpStatus.CREATED).body(workspaceChangeService.createPullRequest(
                currentUserProvider.getCurrentUserAccountId(), workspaceId, createPullRequestRequest));
    }
}
