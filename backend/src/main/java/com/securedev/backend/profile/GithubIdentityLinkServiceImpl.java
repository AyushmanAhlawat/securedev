package com.securedev.backend.profile;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.AuthProperties;
import com.securedev.backend.auth.AuthRateLimiter;
import com.securedev.backend.auth.TotpEnrolmentService;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.github.GithubClient;
import com.securedev.backend.github.GithubCodeExchangeException;
import com.securedev.backend.github.GithubOAuthService;
import com.securedev.backend.github.GithubUserAccessToken;
import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import com.securedev.backend.user.UserAccountRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;

@Service
public class GithubIdentityLinkServiceImpl implements GithubIdentityLinkService {

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubIdentityLinkServiceImpl.class);

    /** The result code the profile page receives (never ids, codes or tokens). */
    enum LinkResult {
        LINKED, DENIED, TAKEN, NOT_SIGNED_IN, BAD_STATE, GITHUB_ERROR;

        String code() {
            return name().toLowerCase().replace('_', '-');
        }
    }

    private final GithubIdentityLinkState githubIdentityLinkState;
    private final GithubOAuthService githubOAuthService;
    private final GithubClient githubClient;
    private final CurrentUserProvider currentUserProvider;
    private final UserAccountRepository userAccountRepository;
    private final AuditService auditService;
    private final AuthProperties authProperties;
    private final TotpEnrolmentService totpEnrolmentService;
    private final AuthRateLimiter authRateLimiter;

    public GithubIdentityLinkServiceImpl(GithubIdentityLinkState githubIdentityLinkState,
                                         GithubOAuthService githubOAuthService, GithubClient githubClient,
                                         CurrentUserProvider currentUserProvider,
                                         UserAccountRepository userAccountRepository, AuditService auditService,
                                         AuthProperties authProperties, TotpEnrolmentService totpEnrolmentService,
                                         AuthRateLimiter authRateLimiter) {
        this.totpEnrolmentService = totpEnrolmentService;
        this.authRateLimiter = authRateLimiter;
        this.githubIdentityLinkState = githubIdentityLinkState;
        this.githubOAuthService = githubOAuthService;
        this.githubClient = githubClient;
        this.currentUserProvider = currentUserProvider;
        this.userAccountRepository = userAccountRepository;
        this.auditService = auditService;
        this.authProperties = authProperties;
    }

    @Override
    public String start(HttpServletRequest request) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        String userSessionId = userSessionIdOf(request)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in"));
        return githubOAuthService.getAppAuthorizationUrl(
                githubIdentityLinkState.issue(me.getCompanyId(), me.getUserAccountId(), userSessionId));
    }

    @Override
    public boolean isLinkState(String state) {
        return githubIdentityLinkState.isLinkState(state);
    }

    @Override
    @Transactional
    public String complete(String state, String authorizationCode, String githubError, HttpServletRequest request) {
        Optional<String> userSessionId = userSessionIdOf(request);
        UserAccount me = userSessionId.isEmpty() ? null : signedInOrNull();
        if (me == null) {
            return profilePage(LinkResult.NOT_SIGNED_IN);
        }
        if (!githubIdentityLinkState.isValidFor(state, me.getCompanyId(), me.getUserAccountId(), userSessionId.get())) {
            return refused(me, LinkResult.BAD_STATE, "bad state");
        }
        if (githubError != null || authorizationCode == null || authorizationCode.isBlank()) {
            return refused(me, LinkResult.DENIED, "not authorized on GitHub");
        }
        GithubUserProfile githubUser;
        try {
            GithubUserAccessToken userAccessToken = githubOAuthService.exchangeAppCode(authorizationCode);
            githubUser = githubClient.getAuthenticatedUserProfile(userAccessToken.value());
        } catch (GithubCodeExchangeException exchangeRefused) {
            return refused(me, LinkResult.GITHUB_ERROR, "github error (" + exchangeRefused.category() + ")");
        } catch (RestClientException githubFailure) {
            LOGGER.warn("Link GitHub: reading the GitHub user failed ({})", githubFailure.getClass().getSimpleName());
            return refused(me, LinkResult.GITHUB_ERROR, "github error");
        }
        if (githubUser == null || githubUser.id() == null || githubUser.login() == null) {
            return refused(me, LinkResult.GITHUB_ERROR, "github error (no user profile)");
        }
        boolean takenByAnother = userAccountRepository.findByCompanyIdAndGithubUserId(me.getCompanyId(), githubUser.id())
                .filter(holder -> !holder.getUserAccountId().equals(me.getUserAccountId()))
                .isPresent();
        if (takenByAnother) {
            return refused(me, LinkResult.TAKEN, "taken");
        }
        UserAccount account = userAccountRepository.findByCompanyIdAndUserAccountId(me.getCompanyId(), me.getUserAccountId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in"));
        account.linkGithubIdentity(githubUser.id(), githubUser.login());
        auditService.recordAuditEvent(AuditEventType.GITHUB_IDENTITY_LINKED, me.getUserAccountId(), null,
                "GitHub user " + githubUser.login());
        return profilePage(LinkResult.LINKED);
    }

    @Override
    @Transactional
    public void unlink(String authenticatorCode) {
        UserAccount me = currentUserProvider.getCurrentUserAccount();
        authRateLimiter.acquire("github-unlink:" + me.getUserAccountId(), ProfileServiceImpl.CHECKS_PER_MINUTE);
        UserAccount account = totpEnrolmentService.requireCurrentCode(me.getCompanyId(), me.getUserAccountId(), authenticatorCode);
        if (account.getGithubUserId() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "No GitHub account is linked");
        }
        String login = account.getGithubLogin();
        account.unlinkGithubIdentity();
        auditService.recordAuditEvent(AuditEventType.GITHUB_IDENTITY_UNLINKED, me.getUserAccountId(), null,
                "GitHub user " + login);
    }

    private UserAccount signedInOrNull() {
        try {
            return currentUserProvider.getCurrentUserAccount();
        } catch (ResponseStatusException notSignedIn) {
            return null;
        }
    }

    private String refused(UserAccount me, LinkResult result, String reason) {
        auditService.recordAuditEvent(AuditEventType.GITHUB_IDENTITY_LINK_REFUSED, me.getUserAccountId(), null, reason);
        return profilePage(result);
    }

    private String profilePage(LinkResult result) {
        return authProperties.frontendBaseUrl() + "/settings/profile?github=" + result.code();
    }

    private static Optional<String> userSessionIdOf(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session != null && session.getAttribute(UserSessionService.USER_SESSION_ID_KEY) instanceof String id
                ? Optional.of(id) : Optional.empty();
    }
}
