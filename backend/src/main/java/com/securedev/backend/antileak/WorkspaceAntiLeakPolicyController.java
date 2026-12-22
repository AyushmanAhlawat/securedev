package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.WorkspaceAntiLeakPolicyResponse;
import com.securedev.backend.user.CurrentUserProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/anti-leak-policy")
public class WorkspaceAntiLeakPolicyController {

    private final WorkspaceAntiLeakPolicyService workspaceAntiLeakPolicyService;
    private final CurrentUserProvider currentUserProvider;

    public WorkspaceAntiLeakPolicyController(WorkspaceAntiLeakPolicyService workspaceAntiLeakPolicyService,
                                             CurrentUserProvider currentUserProvider) {
        this.workspaceAntiLeakPolicyService = workspaceAntiLeakPolicyService;
        this.currentUserProvider = currentUserProvider;
    }

    /** GET /api/v1/workspaces/{workspaceId}/anti-leak-policy (never cached: the watermark time is current). */
    @GetMapping
    public ResponseEntity<WorkspaceAntiLeakPolicyResponse> getWorkspaceAntiLeakPolicy(@PathVariable String workspaceId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(workspaceAntiLeakPolicyService.getWorkspaceAntiLeakPolicy(
                        currentUserProvider.getCurrentUserAccountId(), workspaceId));
    }
}
