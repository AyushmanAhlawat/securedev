package com.securedev.backend.testgate;

import com.securedev.backend.testgate.dto.TestRunResponse;
import com.securedev.backend.testgate.dto.WorkspaceTestRunsResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Feature T: the workspace's test runs (its own user only; everyone else 404). Never cached. */
@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/test-runs")
public class WorkspaceTestRunController {

    private final WorkspaceTestRunService workspaceTestRunService;
    private final CurrentUserProvider currentUserProvider;

    public WorkspaceTestRunController(WorkspaceTestRunService workspaceTestRunService,
                                      CurrentUserProvider currentUserProvider) {
        this.workspaceTestRunService = workspaceTestRunService;
        this.currentUserProvider = currentUserProvider;
    }

    /** 202: started in the background; follow it with GET …/test-runs/{runId}. */
    @PostMapping
    public ResponseEntity<TestRunResponse> startTestRun(@PathVariable String workspaceId) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore())
                .body(workspaceTestRunService.startTestRun(currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }

    @GetMapping
    public ResponseEntity<WorkspaceTestRunsResponse> listTestRuns(@PathVariable String workspaceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(workspaceTestRunService.listTestRuns(currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }

    @GetMapping("/{runId}")
    public ResponseEntity<TestRunResponse> getTestRun(@PathVariable String workspaceId, @PathVariable Long runId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                workspaceTestRunService.getTestRun(currentUserProvider.getCurrentUserAccountId(), workspaceId, runId));
    }
}
