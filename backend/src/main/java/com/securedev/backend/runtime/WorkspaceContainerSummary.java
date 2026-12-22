package com.securedev.backend.runtime;

import java.time.Instant;

/**
 * A SecureDev-managed container as Docker reports it (only containers labelled managed-by=securedev).
 *
 * @param workspaceId value of the securedev.workspace-id label (null if missing)
 * @param companyId   value of the securedev.company label (null if missing: infrastructure, or from before Feature O)
 */
public record WorkspaceContainerSummary(String containerId, String workspaceId, Long companyId, boolean running,
                                        Instant createdAt) {
}
