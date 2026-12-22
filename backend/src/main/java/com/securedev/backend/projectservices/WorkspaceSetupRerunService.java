package com.securedev.backend.projectservices;

import com.securedev.backend.projectservices.dto.WorkspaceSetupLogResponse;

/** Feature C2: "Run setup again" for the workspace's own user. */
public interface WorkspaceSetupRerunService {

    /**
     * @return the setup log right after the start (state RUNNING, the new attempt)
     * @throws org.springframework.web.server.ResponseStatusException 404 not the caller's workspace, 409 nothing
     *         confirmed / no setup commands / already running, 429 (Retry-After) cooldown, 503 the container or the
     *         setup queue could not start
     */
    WorkspaceSetupLogResponse requestRerun(Long actingUserAccountId, String workspaceId);
}
