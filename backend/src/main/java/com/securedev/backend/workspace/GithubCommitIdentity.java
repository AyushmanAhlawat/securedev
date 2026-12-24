package com.securedev.backend.workspace;

import com.securedev.backend.git.GitCommitAuthor;
import com.securedev.backend.user.UserAccount;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Feature F: branches, commits and pull requests carry the member's own GitHub identity (login + noreply address).
 * BS-B2: an account without a linked GitHub identity (a password account) links it first — 409, never "null".
 */
final class GithubCommitIdentity {

    static final String LINK_REQUIRED_MESSAGE =
            "Link your GitHub account first (Settings → Profile) to create branches, commit, push or open pull requests";

    private GithubCommitIdentity() {
    }

    static GitCommitAuthor requireOf(UserAccount userAccount) {
        if (userAccount.getGithubLogin() == null || userAccount.getGithubUserId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, LINK_REQUIRED_MESSAGE);
        }
        return GitCommitAuthor.ofGithubUser(userAccount.getGithubLogin(), userAccount.getGithubUserId());
    }
}
