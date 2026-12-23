package com.securedev.backend.project;

import com.securedev.backend.project.dto.ConnectSharedProjectRequest;
import com.securedev.backend.project.dto.SharedProjectResponse;

import java.util.List;

/**
 * Connecting repos and listing a user's projects.
 * The acting user's id is passed in explicitly, so this service
 * doesn't depend on HTTP sessions (easy to test, easy to split out later).
 */
public interface SharedProjectService {

    /**
     * Connects a GitHub repo; the caller becomes its OWNER (whole project).
     *
     * @throws org.springframework.web.server.ResponseStatusException
     *         400 if owner/repo name is invalid, 409 if the repo is already connected
     */
    SharedProjectResponse connectSharedProject(Long actingUserAccountId, ConnectSharedProjectRequest request);

    /**
     * Feature O4: a repository the owner chose from the company's own GitHub installation (already verified, so no
     * per-user GitHub admin check). An existing active project for it is returned as it is.
     */
    SharedProjectResponse connectFromCompanyInstallation(Long actingUserAccountId, Long githubAppInstallationId,
                                                         String githubRepoOwner, String githubRepoName,
                                                         String defaultBranchName);

    /** Every project the user owns or was invited to, with their role and scope. */
    List<SharedProjectResponse> listMySharedProjects(Long actingUserAccountId);

    /**
     * @throws org.springframework.web.server.ResponseStatusException
     *         404 if the project doesn't exist OR the user has no access
     *         (same answer, so outsiders can't discover which projects exist)
     */
    SharedProjectResponse getSharedProjectForMember(Long actingUserAccountId, Long sharedProjectId);
}