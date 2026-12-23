package com.securedev.backend.profile;

import java.util.List;

/** Settings → Profile: what the endpoints take and answer (no hashes, keys or tokens). */
public final class ProfileResponses {

    private ProfileResponses() {
    }

    /** @param recoveryCodesLeft unused recovery codes (the codes themselves are never shown again) */
    public record ProfileResponse(String displayName, String email, String githubLogin, boolean authenticatorConfirmed,
                                  int recoveryCodesLeft) {
    }

    public record RenameRequest(String displayName) {
    }

    public record ChangePasswordRequest(String currentPassword, String newPassword) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[redacted]";
        }
    }

    public record PasswordChangedResponse(int endedSessions) {
    }

    /** A current authenticator code (new recovery codes, unlinking GitHub). */
    public record AuthenticatorCodeRequest(String code) {
        @Override
        public String toString() {
            return "AuthenticatorCodeRequest[redacted]";
        }
    }

    /** Shown once. */
    public record RecoveryCodesResponse(List<String> recoveryCodes) {
        @Override
        public String toString() {
            return "RecoveryCodesResponse[" + recoveryCodes.size() + " codes]";
        }
    }

    /** GitHub's authorize page to open (signed state inside). */
    public record GithubLinkStartResponse(String authorizeUrl) {
    }
}
