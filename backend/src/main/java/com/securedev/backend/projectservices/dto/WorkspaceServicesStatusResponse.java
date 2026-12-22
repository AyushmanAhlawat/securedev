package com.securedev.backend.projectservices.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * GET /api/v1/workspaces/{id}/services-status: one line per confirmed service. Reasons are fixed texts; never
 * container logs, env values or paths.
 *
 * @param definitionVersion the confirmed version these services come from (null: nothing confirmed)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkspaceServicesStatusResponse(String workspaceId, Integer definitionVersion,
                                              List<ServiceStatusResponse> services) {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ServiceStatusResponse(String alias, String image, int port, String state, String reason) {
    }
}
