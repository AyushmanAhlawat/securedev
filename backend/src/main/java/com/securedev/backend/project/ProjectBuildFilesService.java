package com.securedev.backend.project;

import com.securedev.backend.project.dto.ProjectBuildFilesResponse;
import com.securedev.backend.project.dto.UpdateProjectBuildFilesRequest;

/**
 * Root-level build files (package.json, Cargo.toml, ...) that folder members get READ-ONLY next to their folder.
 */
public interface ProjectBuildFilesService {

    /** Any member, whatever the project status. @throws ResponseStatusException 404 if not a member */
    ProjectBuildFilesResponse getProjectBuildFiles(Long actingUserAccountId, Long sharedProjectId);

    /**
     * Owner only, project ACTIVE. Replaces the list: at most 20 ROOT-level names, no "/", no "..", no ".git",
     * each a regular file in the default branch. Audited BUILD_FILES_CHANGED; existing member workspaces are
     * updated after the commit.
     *
     * @throws org.springframework.web.server.ResponseStatusException 404 not a member, 409 project disabled,
     *         403 not the owner, 400 invalid / duplicate / missing name, 503 repository not reachable
     */
    ProjectBuildFilesResponse updateProjectBuildFiles(Long actingUserAccountId, Long sharedProjectId,
                                                      UpdateProjectBuildFilesRequest updateProjectBuildFilesRequest);
}
