package com.securedev.backend.github;

import java.util.Optional;

import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.securedev.backend.onboarding.GithubConnectService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.auth.SignInMethod;
import com.securedev.backend.auth.UserSessionService;
import jakarta.servlet.http.HttpServletRequest;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.profile.GithubIdentityLinkService;

@RestController
@RequestMapping("/api/v1/github")
public class GithubController {

    private final GithubOAuthService githubOAuthService;
    private final UserAccountService userAccountService;
    private final UserSessionService userSessionService;
    private final AuditService auditService;
    private final GithubConnectService githubConnectService;
    private final GithubIdentityLinkService githubIdentityLinkService;
    /** #9: the old OAuth-App sign-in (no OAuth state); off unless SECUREDEV_LEGACY_GITHUB_SIGNIN=true (never in production). */
    private final boolean legacySignInEnabled;

    public GithubController(
            GithubOAuthService githubOAuthService,
            UserAccountService userAccountService,
            UserSessionService userSessionService,
            AuditService auditService,
            GithubConnectService githubConnectService,
            GithubIdentityLinkService githubIdentityLinkService,
            @org.springframework.beans.factory.annotation.Value("${securedev.auth.legacy-github-signin:false}")
            boolean legacySignInEnabled) {
        this.legacySignInEnabled = legacySignInEnabled;
        this.githubIdentityLinkService = githubIdentityLinkService;
        this.githubConnectService = githubConnectService;
        this.githubOAuthService = githubOAuthService;
        this.userAccountService = userAccountService;
        this.userSessionService = userSessionService;
        this.auditService = auditService;
    }

    @GetMapping("/connect")
    public ResponseEntity<Void> connect() {
        requireLegacySignIn();

        String authorizationUrl =
                githubOAuthService.getAuthorizationUrl();

        return ResponseEntity
                .status(302)
                .header("Location", authorizationUrl)
                .build();
    }

    @GetMapping("/callback")
    public ResponseEntity<String> callback(
            @RequestParam(value = "code", required = false) String code,
            @RequestParam(value = "state", required = false) String state,
            @RequestParam(value = "error", required = false) String githubError,
            @RequestParam(value = "installation_id", required = false) Long installationId,
            @RequestParam(value = "setup_action", required = false) String setupAction,
            HttpServletRequest httpServletRequest
    ) {
        // Feature O4: GitHub's authorize page for "Connect GitHub" comes back with our signed state. Authorized →
        // the GitHub window goes on to GitHub's install page; refused → a page that only learns a result code.
        // Settings → Profile: linking the member's own GitHub identity has its own signed state.
        if (state != null && githubIdentityLinkService.isLinkState(state)) {
            return ResponseEntity.status(302).header("Location",
                    githubIdentityLinkService.complete(state, code, githubError, httpServletRequest)).build();
        }
        if (state != null) {
            Optional<GithubConnectService.ConnectResult> refusal = githubConnectService.completeAuthorization(
                    state, code, githubError, httpServletRequest);
            return ResponseEntity.status(302).header("Location", refusal
                    .map(githubConnectService::callbackPageUrl)
                    .orElseGet(githubConnectService::installUrl)).build();
        }
        // An install or settings change that GitHub sent here (older App settings): nothing is trusted from it,
        // the onboarding page just checks again.
        if (installationId != null || setupAction != null) {
            return ResponseEntity.status(302).header("Location",
                    githubConnectService.callbackPageUrl(GithubConnectService.ConnectResult.INSTALLED)).build();
        }
        requireLegacySignIn();
        if (code == null || code.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The GitHub sign-in did not finish");
        }

        // Identify WHO signed in (the OAuth token is used once and discarded), then remember them in their own session.
        GithubUserProfile githubUserProfile =
                githubOAuthService.fetchSignedInUserProfile(code);

        UserAccount signedInUserAccount = userAccountService.signInGithubUser(
                githubUserProfile.id(),
                githubUserProfile.login(),
                githubUserProfile.name()
        );

        // Until O3: the same server-side session (SDSESSION) as a password sign-in.
        userSessionService.start(signedInUserAccount, SignInMethod.GITHUB_LEGACY, httpServletRequest);

        auditService.recordAuditEvent(AuditEventType.USER_SIGNED_IN,
                signedInUserAccount.getUserAccountId(), null, signedInUserAccount.getGithubLogin());

        return ResponseEntity.ok(
                "Signed in to SecureDev as " + signedInUserAccount.getGithubLogin()
        );
    }

    /** Switched off: the old sign-in does not exist (404), like any unknown route. */
    private void requireLegacySignIn() {
        if (!legacySignInEnabled) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
