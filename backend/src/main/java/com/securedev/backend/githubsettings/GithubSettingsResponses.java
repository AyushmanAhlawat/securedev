package com.securedev.backend.githubsettings;

import java.time.Instant;
import java.util.List;

/** Settings → GitHub: the company's connection as SecureDev knows it (no tokens, no GitHub internals). */
public final class GithubSettingsResponses {

    private GithubSettingsResponses() {
    }

    /**
     * @param manageOnGithubUrl GitHub's page where the App's account and repositories are chosen (null when the App
     *                          is not configured on this server)
     */
    public record GithubSettingsResponse(boolean connected, List<InstallationResponse> installations,
                                         String manageOnGithubUrl, long projectCount, long disabledProjectCount) {
    }

    /** @param status ACTIVE, SUSPENDED or REMOVED */
    public record InstallationResponse(Long installationId, String accountLogin, String status, Instant linkedAt,
                                       String linkedBy) {
    }

    /**
     * One repository the company's GitHub connection can access now.
     *
     * @param projectId     the project made from it, or null
     * @param projectStatus that project's status, or null
     */
    public record SettingsRepositoryResponse(Long installationId, String owner, String name, boolean privateRepository,
                                             Long projectId, String projectStatus) {
    }

    /** Check again: what changed in SecureDev after asking GitHub. */
    public record GithubAccessCheckResponse(int repositoryCount, int disabledProjects, int enabledProjects) {
    }
}
