package com.securedev.backend.antileak;

import com.securedev.backend.antileak.dto.ReportWorkspaceSecurityEventRequest;
import com.securedev.backend.user.CurrentUserProvider;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/security-events")
public class WorkspaceSecurityEventController {

    private final WorkspaceSecurityEventService workspaceSecurityEventService;
    private final CurrentUserProvider currentUserProvider;

    public WorkspaceSecurityEventController(WorkspaceSecurityEventService workspaceSecurityEventService,
                                            CurrentUserProvider currentUserProvider) {
        this.workspaceSecurityEventService = workspaceSecurityEventService;
        this.currentUserProvider = currentUserProvider;
    }

    /** POST body: {"type": "COPY_BLOCKED" | "PRINT_BLOCKED" | "FOCUS_LOST" | "DEVTOOLS_OPENED", "count": 1-1000} → 202 */
    @PostMapping
    public ResponseEntity<Void> reportSecurityEvent(
            @PathVariable String workspaceId,
            @Valid @RequestBody ReportWorkspaceSecurityEventRequest reportWorkspaceSecurityEventRequest) {
        workspaceSecurityEventService.reportSecurityEvent(currentUserProvider.getCurrentUserAccountId(),
                workspaceId, reportWorkspaceSecurityEventRequest);
        return ResponseEntity.accepted().build();
    }
}
