package com.securedev.backend.user;

import java.util.Optional;

/**
 * User operations for the rest of the app.
 * Other modules depend on this interface only.
 */
public interface UserAccountService {

    /**
     * Called after a successful GitHub sign-in (until Feature O2 replaces it): finds the one account linked to this
     * GitHub user and updates its login name / display name. Accounts are no longer created here: people join a
     * company by invite.
     *
     * @param githubUserId GitHub's permanent numeric id
     * @param githubLogin  current GitHub username
     * @param displayName  GitHub profile name (may be null)
     * @return the signed-in account
     * @throws org.springframework.web.server.ResponseStatusException 403 if no account is linked, 409 if several are
     */
    UserAccount signInGithubUser(Long githubUserId, String githubLogin, String displayName);

    /**
     * @throws org.springframework.web.server.ResponseStatusException 404 if not found in this company
     */
    UserAccount getUserAccountById(Long companyId, Long userAccountId);

    /** Used when an owner invites someone by GitHub username (within the company). */
    Optional<UserAccount> findUserAccountByGithubLogin(Long companyId, String githubLogin);
}