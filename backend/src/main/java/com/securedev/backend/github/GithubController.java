package com.securedev.backend.github;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;

@RestController
@RequestMapping("/api/v1/github")
public class GithubController {

    private final GithubOAuthService githubOAuthService;
    private final UserAccountService userAccountService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditService auditService;

    public GithubController(
            GithubOAuthService githubOAuthService,
            UserAccountService userAccountService,
            CurrentUserProvider currentUserProvider,
            AuditService auditService
    ) {
        this.githubOAuthService = githubOAuthService;
        this.userAccountService = userAccountService;
        this.currentUserProvider = currentUserProvider;
        this.auditService = auditService;
    }

    @GetMapping("/connect")
    public ResponseEntity<Void> connect() {

        String authorizationUrl =
                githubOAuthService.getAuthorizationUrl();

        return ResponseEntity
                .status(302)
                .header("Location", authorizationUrl)
                .build();
    }

    @GetMapping("/callback")
    public ResponseEntity<String> callback(
            @RequestParam("code") String code
    ) {

        // Identify WHO signed in (the OAuth token is used once and discarded), then remember them in their own session.
        GithubUserProfile githubUserProfile =
                githubOAuthService.fetchSignedInUserProfile(code);

        UserAccount signedInUserAccount = userAccountService.signInGithubUser(
                githubUserProfile.id(),
                githubUserProfile.login(),
                githubUserProfile.name()
        );

        currentUserProvider.signInCurrentUser(signedInUserAccount.getUserAccountId(),
                signedInUserAccount.getCompanyId());

        auditService.recordAuditEvent(AuditEventType.USER_SIGNED_IN,
                signedInUserAccount.getUserAccountId(), null, signedInUserAccount.getGithubLogin());

        return ResponseEntity.ok(
                "Signed in to SecureDev as " + signedInUserAccount.getGithubLogin()
        );
    }
}
