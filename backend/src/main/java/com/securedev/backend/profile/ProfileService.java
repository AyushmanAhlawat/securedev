package com.securedev.backend.profile;

import com.securedev.backend.profile.ProfileResponses.PasswordChangedResponse;
import com.securedev.backend.profile.ProfileResponses.ProfileResponse;
import jakarta.servlet.http.HttpServletRequest;

import java.util.List;

/** Settings → Profile: the signed-in member's own name, password and recovery codes. */
public interface ProfileService {

    ProfileResponse getMyProfile();

    ProfileResponse rename(String displayName);

    /** Checks the current password; on success every other session of the member ends. */
    PasswordChangedResponse changePassword(String currentPassword, String newPassword, HttpServletRequest request);

    /** New recovery codes (shown once) for a current authenticator code. */
    List<String> regenerateRecoveryCodes(String code);
}
