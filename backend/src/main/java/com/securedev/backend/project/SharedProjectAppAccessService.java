package com.securedev.backend.project;

import java.util.Optional;

/**
 * Reacts to GitHub telling us the App's access changed (webhooks). Every status change writes an
 * audit event with no actor (the system did it).
 */
public interface SharedProjectAppAccessService {

    /**
     * The ACTIVE project for a repo, only if it is linked to exactly this installation.
     *
     * @param githubRepoFullName "owner/name" from the webhook payload
     */
    Optional<GithubLinkedProject> findActiveProjectForRepository(Long githubAppInstallationId, String githubRepoFullName);

    /**
     * Installation deleted → APP_ACCESS_REMOVED (all its projects); suspended → APP_SUSPENDED (ACTIVE ones only).
     *
     * @return how many projects changed
     */
    int disableProjectsForInstallation(Long githubAppInstallationId, SharedProjectStatus disabledStatus);

    /** Unsuspended: APP_SUSPENDED → ACTIVE only (removed projects need the owner to reconnect). */
    int enableProjectsForInstallation(Long githubAppInstallationId);

    /** The repo was removed from the installation → APP_ACCESS_REMOVED. @return true if a project changed */
    boolean disableProjectForRepository(Long githubAppInstallationId, String githubRepoFullName);

    /**
     * O4-B1: the repository was given back to the App (installation_repositories "added"): a project the removal had
     * disabled (APP_ACCESS_REMOVED) becomes ACTIVE again. Suspended or active projects are left as they are.
     */
    boolean enableProjectForRepository(Long githubAppInstallationId, String githubRepoFullName);

    /**
     * GitHub says the repository's default branch is now this one (push webhook): stores it and audits
     * PROJECT_DEFAULT_BRANCH_CHANGED. No-op if unchanged, the project is unknown, or the name is invalid.
     *
     * @return true if the stored default branch changed
     */
    boolean changeDefaultBranch(Long sharedProjectId, String githubDefaultBranchName);

    /** Feature O4: has a company linked this installation? (Webhooks for any other installation are rejected.) */
    boolean isKnownInstallation(Long githubAppInstallationId);
}
