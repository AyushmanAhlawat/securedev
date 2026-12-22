package com.securedev.backend.projectservices.dto;

import java.util.List;

/**
 * POST /api/v1/projects/{id}/services/import-compose: a proposal to review and PUT, plus what was left out.
 *
 * @param composeFileName which file on the default branch was read
 * @param leftOut         names of what was not imported and why (never values)
 */
public record ComposeImportResponse(String composeFileName, ServicesDefinitionResponse proposal, List<String> leftOut) {
}
