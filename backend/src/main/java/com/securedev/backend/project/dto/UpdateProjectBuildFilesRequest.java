package com.securedev.backend.project.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.securedev.backend.project.ProjectBuildFiles;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * Body of PUT /api/v1/projects/{id}/build-files: the full list (replaces the previous one), e.g.
 * {"fileNames": ["package.json", "pnpm-lock.yaml"]}. Root-level names only.
 *
 * @param unknownFields any other JSON field fails validation (400)
 */
public record UpdateProjectBuildFilesRequest(
        @NotNull @Size(max = ProjectBuildFiles.MAX_BUILD_FILES) List<String> fileNames,
        @JsonAnySetter @Size(max = 0) Map<String, Object> unknownFields
) {
}
