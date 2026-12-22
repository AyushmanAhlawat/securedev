package com.securedev.backend.user.dto;

import com.securedev.backend.user.UserAccount;

/** Public view of a user (safe to send to the browser). */
public record UserAccountResponse(
        Long userAccountId,
        String githubLogin,
        String displayName
) {
    public static UserAccountResponse from(UserAccount userAccount) {
        return new UserAccountResponse(
                userAccount.getUserAccountId(),
                userAccount.getGithubLogin(),
                userAccount.getDisplayName()
        );
    }
}