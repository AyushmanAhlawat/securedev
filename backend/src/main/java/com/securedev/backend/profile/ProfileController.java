package com.securedev.backend.profile;

import com.securedev.backend.profile.ProfileResponses.ChangePasswordRequest;
import com.securedev.backend.profile.ProfileResponses.GithubLinkStartResponse;
import com.securedev.backend.profile.ProfileResponses.PasswordChangedResponse;
import com.securedev.backend.profile.ProfileResponses.ProfileResponse;
import com.securedev.backend.profile.ProfileResponses.AuthenticatorCodeRequest;
import com.securedev.backend.profile.ProfileResponses.RecoveryCodesResponse;
import com.securedev.backend.profile.ProfileResponses.RenameRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Settings → Profile (sessions: MySessionsController). */
@RestController
public class ProfileController {

    private final ProfileService profileService;
    private final GithubIdentityLinkService githubIdentityLinkService;

    public ProfileController(ProfileService profileService, GithubIdentityLinkService githubIdentityLinkService) {
        this.profileService = profileService;
        this.githubIdentityLinkService = githubIdentityLinkService;
    }

    @GetMapping("/api/v1/me/profile")
    public ProfileResponse getMyProfile() {
        return profileService.getMyProfile();
    }

    @PutMapping("/api/v1/me/profile")
    public ProfileResponse rename(@RequestBody RenameRequest body) {
        return profileService.rename(body.displayName());
    }

    @PostMapping("/api/v1/me/password")
    public PasswordChangedResponse changePassword(@RequestBody ChangePasswordRequest body, HttpServletRequest request) {
        return profileService.changePassword(body.currentPassword(), body.newPassword(), request);
    }

    /** The new codes are in the body only, never cached. */
    @PostMapping("/api/v1/me/recovery-codes")
    public ResponseEntity<RecoveryCodesResponse> regenerateRecoveryCodes(@RequestBody AuthenticatorCodeRequest body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new RecoveryCodesResponse(profileService.regenerateRecoveryCodes(body.code())));
    }

    @PostMapping("/api/v1/me/github-unlink")
    public ResponseEntity<Void> unlinkGithub(@RequestBody AuthenticatorCodeRequest body) {
        githubIdentityLinkService.unlink(body.code());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/me/github-link")
    public GithubLinkStartResponse startGithubLink(HttpServletRequest request) {
        return new GithubLinkStartResponse(githubIdentityLinkService.start(request));
    }
}
