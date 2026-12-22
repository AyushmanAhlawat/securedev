package com.securedev.backend.projectservices.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * GET/PUT /api/v1/projects/{id}/services.
 *
 * @param proposed owner only: what the repo (or a review) proposes, waiting for confirmation
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProjectServicesResponse(
        Long sharedProjectId,
        ServicesDefinitionResponse confirmed,
        ServicesDefinitionResponse proposed,
        List<String> approvedImages
) {
}
