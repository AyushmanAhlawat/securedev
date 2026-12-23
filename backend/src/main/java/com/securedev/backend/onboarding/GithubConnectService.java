package com.securedev.backend.onboarding;

import com.securedev.backend.access.Permission;
import com.securedev.backend.access.PermissionService;
import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.auth.AuthProperties;
import com.securedev.backend.auth.KeyedHasher;
import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.github.GithubClient;
import com.securedev.backend.github.GithubCodeExchangeException;
import com.securedev.backend.github.GithubOAuthService;
import com.securedev.backend.github.GithubOrgMembership;
import com.securedev.backend.github.GithubUserAccessToken;
import com.securedev.backend.github.GithubUserInstallation;
import com.securedev.backend.github.dto.GithubUserProfile;
import com.securedev.backend.githubapp.GithubAppProperties;
import com.securedev.backend.githubapp.GithubInstallation;
import com.securedev.backend.githubapp.GithubInstallationRepository;
import com.securedev.backend.onboarding.GithubConnectStore.PendingConnect;
import com.securedev.backend.onboarding.OnboardingResponses.ConnectStatusResponse;
import com.securedev.backend.onboarding.OnboardingResponses.InstallationChoiceResponse;
import com.securedev.backend.user.CurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Feature O4 "Connect GitHub" (docs/github-connect-analysis.md, option A). The owner authorizes the GitHub App first
 * (that page always comes back); the user token stays in server memory (GithubConnectStore, ≤15 min, this sign-in
 * session only). The onboarding page then polls the installations that user can access, and the owner picks one,
 * which is checked again with GitHub before it is linked; the token is then discarded. GitHub never has to redirect
 * back after an installation, and webhooks never link anything.
 * <p>
 * O4-G1: only installations the user owns are linkable: their own personal account, or an organization they are an
 * active owner of (needs the App's "Members: read" organization permission).
 */
@Service
public class GithubConnectService {

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubConnectService.class);
    static final Duration GITHUB_CHECK_INTERVAL = Duration.ofSeconds(3);

    /** The result code the GitHub window's last page receives (never ids, codes or tokens). */
    public enum ConnectResult {
        INSTALLED, DENIED, NOT_SIGNED_IN, BAD_STATE, NOT_PERMITTED, GITHUB_ERROR;

        public String code() {
            return name().toLowerCase().replace('_', '-');
        }
    }

    /** Why an installation cannot be linked (null = it can). */
    enum Unlinkable { LINKED_ELSEWHERE, NOT_OWNER, ORG_PERMISSION_NOT_ACCEPTED, UNSUPPORTED_ACCOUNT }

    private final GithubConnectStore githubConnectStore;
    private final GithubInstallationRepository githubInstallationRepository;
    private final GithubOAuthService githubOAuthService;
    private final GithubClient githubClient;
    private final GithubAppProperties githubAppProperties;
    private final GithubInstallState githubInstallState;
    private final KeyedHasher keyedHasher;
    private final CurrentUserProvider currentUserProvider;
    private final CompanyContext companyContext;
    private final AuditService auditService;
    private final AuthProperties authProperties;
    private final Clock clock;
    private final PermissionService permissionService;

    public GithubConnectService(GithubConnectStore githubConnectStore,
                                GithubInstallationRepository githubInstallationRepository,
                                GithubOAuthService githubOAuthService, GithubClient githubClient,
                                GithubAppProperties githubAppProperties, GithubInstallState githubInstallState,
                                KeyedHasher keyedHasher, CurrentUserProvider currentUserProvider,
                                CompanyContext companyContext, AuditService auditService,
                                AuthProperties authProperties,
                                PermissionService permissionService) {
        this.permissionService = permissionService;
        this.githubConnectStore = githubConnectStore;
        this.githubInstallationRepository = githubInstallationRepository;
        this.githubOAuthService = githubOAuthService;
        this.githubClient = githubClient;
        this.githubAppProperties = githubAppProperties;
        this.githubInstallState = githubInstallState;
        this.keyedHasher = keyedHasher;
        this.currentUserProvider = currentUserProvider;
        this.companyContext = companyContext;
        this.auditService = auditService;
        this.authProperties = authProperties;
        this.clock = Clock.systemUTC();
    }

    /** Step 1: a new pending connect for this sign-in session, and GitHub's authorize page for it. */
    public String start(HttpServletRequest request) {
        UserAccount owner = requireOwner();
        installUrl(); // refuse early when the App's URL name is not configured
        String nonce = keyedHasher.newToken(16);
        githubConnectStore.put(new PendingConnect(owner.getCompanyId(), owner.getUserAccountId(),
                userSessionIdOf(request), nonce, clock.instant().plus(GithubConnectStore.TIME_TO_LIVE)), clock.instant());
        auditService.recordAuditEvent(AuditEventType.GITHUB_CONNECT_STARTED, owner.getUserAccountId(), null, null);
        return githubOAuthService.getAppAuthorizationUrl(
                githubInstallState.issue(owner.getCompanyId(), owner.getUserAccountId(), nonce));
    }

    /**
     * Step 2, GitHub's authorize page came back: the state must belong to this session's pending connect; the code
     * becomes the user token, kept in memory only.
     *
     * @return empty when authorized (the GitHub window goes on to GitHub's install page), else the refusal
     */
    public Optional<ConnectResult> completeAuthorization(String state, String authorizationCode, String githubError,
                                                         HttpServletRequest request) {
        Optional<UserAccount> signedIn = currentUser();
        if (signedIn.isEmpty()) {
            return Optional.of(ConnectResult.NOT_SIGNED_IN);
        }
        UserAccount user = signedIn.get();
        String userSessionId = userSessionIdOf(request);
        synchronized (githubConnectStore) {
            Optional<PendingConnect> pending = githubConnectStore.find(userSessionId)
                    .filter(candidate -> !candidate.isExpiredAt(clock.instant()) && !candidate.isAuthorized()
                            && githubInstallState.isValidFor(state, user.getCompanyId(), user.getUserAccountId(),
                            candidate.nonce));
            if (pending.isEmpty()) {
                return Optional.of(refused(user, "callback", ConnectResult.BAD_STATE, "bad state"));
            }
            if (!permissionService.has(user, Permission.GITHUB_MANAGE)) {
                githubConnectStore.discard(userSessionId);
                return Optional.of(refused(user, "callback", ConnectResult.NOT_PERMITTED, "not permitted"));
            }
            if (githubError != null || authorizationCode == null || authorizationCode.isBlank()) {
                githubConnectStore.discard(userSessionId);
                return Optional.of(refused(user, "callback", ConnectResult.DENIED, "not authorized on GitHub"));
            }
            try {
                GithubUserAccessToken userAccessToken = githubOAuthService.exchangeAppCode(authorizationCode);
                GithubUserProfile githubUser = githubClient.getAuthenticatedUserProfile(userAccessToken.value());
                if (githubUser == null || githubUser.id() == null) {
                    throw new GithubCodeExchangeException("no user profile");
                }
                pending.get().userAccessToken = userAccessToken;
                pending.get().githubUserId = githubUser.id();
                pending.get().githubLogin = githubUser.login();
            } catch (GithubCodeExchangeException exchangeRefused) {
                githubConnectStore.discard(userSessionId);
                return Optional.of(refused(user, "callback", ConnectResult.GITHUB_ERROR,
                        "github error (" + exchangeRefused.category() + ")"));
            } catch (RestClientException githubFailure) {
                githubConnectStore.discard(userSessionId);
                String category = failureCategoryOf(githubFailure);
                LOGGER.warn("Connect GitHub: reading the GitHub user failed ({})", category);
                return Optional.of(refused(user, "callback", ConnectResult.GITHUB_ERROR,
                        "github error (" + category + ")"));
            }
            auditService.recordAuditEvent(AuditEventType.GITHUB_CONNECT_AUTHORIZED, user.getUserAccountId(), null,
                    "GitHub user " + pending.get().githubLogin);
            return Optional.empty();
        }
    }

    /** What the onboarding page shows; GitHub is asked at most every 3 seconds per connect. */
    @Transactional(readOnly = true)
    public ConnectStatusResponse status(HttpServletRequest request) {
        UserAccount owner = requireOwner();
        String userSessionId = userSessionIdOf(request);
        synchronized (githubConnectStore) {
            Optional<PendingConnect> found = githubConnectStore.find(userSessionId)
                    .filter(pending -> pending.userAccountId.equals(owner.getUserAccountId()));
            if (found.isEmpty()) {
                return new ConnectStatusResponse("NONE", null, null, installUrl(), List.of());
            }
            PendingConnect pending = found.get();
            if (pending.isExpiredAt(clock.instant())) {
                githubConnectStore.discard(userSessionId);
                return new ConnectStatusResponse("EXPIRED", null, null, installUrl(), List.of());
            }
            if (!pending.isAuthorized()) {
                return new ConnectStatusResponse("AUTHORIZING", pending.expiresAt, null, installUrl(), List.of());
            }
            if (pending.cachedInstallations == null
                    || !clock.instant().isBefore(pending.cachedAt.plus(GITHUB_CHECK_INTERVAL))) {
                pending.cachedInstallations = evaluate(pending, owner.getCompanyId());
                pending.cachedAt = clock.instant();
            }
            return new ConnectStatusResponse("READY", pending.expiresAt, pending.githubLogin, installUrl(),
                    pending.cachedInstallations);
        }
    }

    /** Step 3: the owner's pick, checked again with GitHub right now; linked, then the token is discarded. */
    @Transactional
    public void choose(Long installationId, HttpServletRequest request) {
        UserAccount owner = requireOwner();
        String userSessionId = userSessionIdOf(request);
        synchronized (githubConnectStore) {
            PendingConnect pending = githubConnectStore.find(userSessionId)
                    .filter(candidate -> candidate.userAccountId.equals(owner.getUserAccountId())
                            && candidate.isAuthorized() && !candidate.isExpiredAt(clock.instant()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.GONE,
                            "This GitHub connection expired. Please choose Connect GitHub again."));
            InstallationChoiceResponse chosen = evaluate(pending, owner.getCompanyId()).stream()
                    .filter(installation -> installation.installationId().equals(installationId))
                    .findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Choose one of the installations GitHub lists for you"));
            if (!chosen.linkable()) {
                refused(owner, "choose", ConnectResult.NOT_PERMITTED,
                        chosen.reason().toLowerCase().replace('_', ' '));
                throw unlinkableError(Unlinkable.valueOf(chosen.reason()));
            }
            link(owner, installationId, chosen.accountLogin());
            githubConnectStore.discard(userSessionId);
        }
    }

    public void cancel(HttpServletRequest request) {
        requireOwner();
        githubConnectStore.discard(userSessionIdOf(request));
    }

    /** Where the GitHub window goes after a refused authorization: a page that only learns the result code. */
    public String callbackPageUrl(ConnectResult result) {
        return authProperties.frontendBaseUrl() + "/onboarding/github/done?result=" + result.code();
    }

    /** GitHub's page to install the App (on an account it is not installed on yet, or to change one). */
    public String installUrl() {
        if (githubAppProperties.slug() == null || githubAppProperties.slug().isBlank()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Connecting GitHub is not configured on this server yet (GITHUB_APP_SLUG)");
        }
        return "https://github.com/apps/" + URLEncoder.encode(githubAppProperties.slug(), StandardCharsets.UTF_8)
                + "/installations/new";
    }

    /** The installations the token's user can access, each marked linkable or why not (O4-G1). */
    private List<InstallationChoiceResponse> evaluate(PendingConnect pending, Long companyId) {
        String token = pending.userAccessToken.value();
        List<InstallationChoiceResponse> choices = new ArrayList<>();
        Map<String, GithubOrgMembership> memberships = new HashMap<>();
        try {
            for (GithubUserInstallation installation : githubClient.listUserInstallations(token)) {
                Unlinkable reason = unlinkableReason(installation, pending.githubUserId, companyId, token, memberships);
                choices.add(new InstallationChoiceResponse(installation.installationId(), installation.accountLogin(),
                        installation.accountType(), installation.repositorySelection(), reason == null,
                        reason == null ? null : reason.name()));
            }
        } catch (RestClientException githubFailure) {
            LOGGER.warn("Connect GitHub: listing installations failed ({})", failureCategoryOf(githubFailure));
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "GitHub did not answer. SecureDev will try again in a moment.");
        }
        return choices;
    }

    private Unlinkable unlinkableReason(GithubUserInstallation installation, Long githubUserId, Long companyId,
                                        String token, Map<String, GithubOrgMembership> memberships) {
        if (isLinkedElsewhere(installation.installationId(), companyId)) {
            return Unlinkable.LINKED_ELSEWHERE;
        }
        if ("User".equals(installation.accountType())) {
            return githubUserId.equals(installation.accountId()) ? null : Unlinkable.NOT_OWNER;
        }
        if ("Organization".equals(installation.accountType()) && installation.accountLogin() != null) {
            GithubOrgMembership membership = memberships.computeIfAbsent(installation.accountLogin(),
                    organization -> githubClient.getOrgMembership(token, organization));
            return switch (membership) {
                case OWNER -> null;
                case NOT_OWNER -> Unlinkable.NOT_OWNER;
                case PERMISSION_NOT_ACCEPTED -> Unlinkable.ORG_PERMISSION_NOT_ACCEPTED;
            };
        }
        return Unlinkable.UNSUPPORTED_ACCOUNT;
    }

    private static ResponseStatusException unlinkableError(Unlinkable reason) {
        return switch (reason) {
            case LINKED_ELSEWHERE -> new ResponseStatusException(HttpStatus.CONFLICT,
                    "That GitHub installation is already used by another SecureDev company");
            case NOT_OWNER -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only the account's owner (or an owner of the organization) can connect this installation");
            case ORG_PERMISSION_NOT_ACCEPTED -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "An owner of this organization must first accept SecureDev's updated permissions on GitHub");
            case UNSUPPORTED_ACCOUNT -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "SecureDev can connect personal accounts and organizations only");
        };
    }

    private void link(UserAccount owner, Long installationId, String accountLogin) {
        Optional<GithubInstallation> existing = githubInstallationRepository.findByGithubInstallationId(installationId);
        if (existing.isPresent()) {
            existing.get().relink(accountLogin, owner.getUserAccountId(), clock.instant());
        } else {
            githubInstallationRepository.save(new GithubInstallation(installationId, owner.getCompanyId(),
                    accountLogin, owner.getUserAccountId(), clock.instant()));
        }
        auditService.recordAuditEvent(AuditEventType.GITHUB_INSTALLATION_LINKED, owner.getUserAccountId(), null,
                "installation #" + installationId + " (" + accountLogin + ")");
    }

    private boolean isLinkedElsewhere(Long installationId, Long companyId) {
        return githubInstallationRepository.findByGithubInstallationId(installationId)
                .filter(installation -> !installation.getCompanyId().equals(companyId))
                .isPresent();
    }

    /** Connecting GitHub needs github.manage. */
    private UserAccount requireOwner() {
        return permissionService.requirePermission(Permission.GITHUB_MANAGE);
    }

    private Optional<UserAccount> currentUser() {
        try {
            return Optional.of(currentUserProvider.getCurrentUserAccount());
        } catch (ResponseStatusException notSignedIn) {
            return Optional.empty();
        }
    }

    private static String userSessionIdOf(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute(UserSessionService.USER_SESSION_ID_KEY) instanceof String id) {
            return id;
        }
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in");
    }

    private ConnectResult refused(UserAccount user, String where, ConnectResult result, String reason) {
        companyContext.runAs(user.getCompanyId(), () -> auditService.recordAuditEvent(
                AuditEventType.GITHUB_INSTALLATION_REFUSED, user.getUserAccountId(), null, where + ": " + reason));
        return result;
    }

    /** For the log and audit: an HTTP status from GitHub, or the failure's class name (never its message). */
    private static String failureCategoryOf(RuntimeException githubFailure) {
        return githubFailure instanceof RestClientResponseException httpFailure
                ? "HTTP " + httpFailure.getStatusCode().value() : githubFailure.getClass().getSimpleName();
    }
}
