package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.WorkspaceAntiLeakPolicyResponse;

/** The anti-leak rules for the caller's own workspace (project settings + the caller's watermark). */
public interface WorkspaceAntiLeakPolicyService {

    /**
     * @throws org.springframework.web.server.ResponseStatusException same as every workspace route:
     *         404 not the caller's workspace / no access, 409 not READY or project disabled
     */
    WorkspaceAntiLeakPolicyResponse getWorkspaceAntiLeakPolicy(Long actingUserAccountId, String workspaceId);
}
