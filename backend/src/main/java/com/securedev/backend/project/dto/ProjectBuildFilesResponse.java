package com.securedev.backend.project.dto;

import java.time.Instant;
import java.util.List;

/** GET/PUT /api/v1/projects/{id}/build-files. updatedAt null = never set. */
public record ProjectBuildFilesResponse(Long sharedProjectId, List<String> fileNames, Instant updatedAt) {
}
