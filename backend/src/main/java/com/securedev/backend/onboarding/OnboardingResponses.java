package com.securedev.backend.onboarding;

import java.util.List;

/** Feature O4: what GET /api/v1/me and the onboarding endpoints answer (no tokens, no secrets). */
public final class OnboardingResponses {

    private OnboardingResponses() {
    }

    /** @param roleName the built-in role's name or the custom role's name */
    public record MeResponse(MeUser user, MeCompany company, String role, String roleName, List<String> permissions,
                             Onboarding onboarding) {
    }

    public record MeUser(Long userAccountId, String displayName, String email, String githubLogin) {
    }

    public record MeCompany(Long companyId, String name, String slug) {
    }

    public record Onboarding(boolean githubConnected, long projectCount, String nextStep) {
    }

    /** Connect GitHub: the authorize page to open (signed state inside). */
    public record ConnectStartResponse(String authorizeUrl) {
    }

    /**
     * Connect GitHub, as the onboarding page polls it.
     *
     * @param status     NONE (nothing pending), AUTHORIZING (waiting for GitHub's authorize page), READY, EXPIRED
     * @param installUrl GitHub's page to install the App on another account
     */
    public record ConnectStatusResponse(String status, java.time.Instant expiresAt, String githubLogin,
                                        String installUrl, List<InstallationChoiceResponse> installations) {
    }

    /**
     * One installation the authorized GitHub user can access.
     *
     * @param reason null when linkable; else LINKED_ELSEWHERE, NOT_OWNER, ORG_PERMISSION_NOT_ACCEPTED or
     *               UNSUPPORTED_ACCOUNT
     */
    public record InstallationChoiceResponse(Long installationId, String accountLogin, String accountType,
                                             String repositorySelection, boolean linkable, String reason) {
    }

    public record InstallationRepositoryResponse(Long installationId, String owner, String name, String defaultBranch,
                                                 boolean privateRepository, boolean connected) {
    }

    public record RepositoryChoice(String owner, String name) {
    }

    public record ChooseRepositoriesRequest(List<RepositoryChoice> repositories) {
    }

    public record CreatedProjectResponse(Long sharedProjectId, String githubRepoFullName, String defaultBranchName) {
    }
}
