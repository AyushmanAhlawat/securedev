package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.ReportWorkspaceSecurityEventRequest;

/** Records anti-leak events reported by the caller's browser in the project's audit log. */
public interface WorkspaceSecurityEventService {

    /**
     * Records BROWSER_SECURITY_EVENT "&lt;type&gt; x&lt;count&gt;". The request is already validated.
     *
     * @throws org.springframework.web.server.ResponseStatusException same access rules as every workspace
     *         route (404/409), and 429 if the user reports too often
     */
    void reportSecurityEvent(Long actingUserAccountId, String workspaceId, ReportWorkspaceSecurityEventRequest request);
}
