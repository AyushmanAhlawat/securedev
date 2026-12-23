package com.securedev.backend.auth;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import com.securedev.backend.company.CompanyContext;
import com.securedev.backend.user.SessionCurrentUserProvider;
import com.securedev.backend.user.UserAccount;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Feature O2: the only writer of sign-in sessions (cookie SDSESSION). A new session id at every sign-in (no fixation),
 * a user_sessions row per browser, checked on each request (revoked, past the absolute limit, account or company
 * gone), "your sessions" and sign-out (here or everywhere).
 */
@Service
public class UserSessionService {

    /** The user_sessions row of this browser. */
    public static final String USER_SESSION_ID_KEY = "securedev.userSessionId";
    /** A sign-up between "signup" and "company created" (no company yet). */
    public static final String SIGNUP_ID_KEY = "securedev.signupId";
    /** Password checked but no authenticator yet: only TOTP enrolment is allowed. */
    public static final String ENROLMENT_KEY = "securedev.authenticatorEnrolment";

    private static final Duration LAST_SEEN_EVERY = Duration.ofMinutes(1);
    private static final int USER_AGENT_LENGTH = 120;

    private final UserSessionRepository userSessionRepository;
    private final AuthProperties authProperties;
    private final AuditService auditService;
    private final CompanyContext companyContext;
    private final Clock clock;

    public UserSessionService(UserSessionRepository userSessionRepository, AuthProperties authProperties,
                              AuditService auditService, CompanyContext companyContext) {
        this.userSessionRepository = userSessionRepository;
        this.authProperties = authProperties;
        this.auditService = auditService;
        this.companyContext = companyContext;
        this.clock = Clock.systemUTC();
    }

    /** Signs the user in on this browser: new session id, only the sign-in attributes, a new row. */
    @Transactional
    public void start(UserAccount userAccount, SignInMethod signInMethod, HttpServletRequest request) {
        HttpSession oldSession = request.getSession(false);
        if (oldSession != null) {
            oldSession.invalidate(); // nothing from before sign-in (sign-up, enrolment) carries over
        }
        HttpSession session = request.getSession(true);
        Instant now = clock.instant();
        UserSession userSession = userSessionRepository.save(new UserSession(UUID.randomUUID().toString(),
                userAccount.getCompanyId(), userAccount.getUserAccountId(), signInMethod,
                userAgentOf(request), now, now.plus(authProperties.sessionAbsoluteLifetime())));
        session.setAttribute(SessionCurrentUserProvider.SESSION_USER_ACCOUNT_ID_KEY, userAccount.getUserAccountId());
        session.setAttribute(SessionCurrentUserProvider.SESSION_COMPANY_ID_KEY, userAccount.getCompanyId());
        session.setAttribute(USER_SESSION_ID_KEY, userSession.getUserSessionId());
    }

    /**
     * Run before every request (SessionValidationFilter). A session that names a user must have a usable row of that
     * user and company; otherwise it is ended, and the request continues as signed out.
     */
    @Transactional
    public void validate(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(SessionCurrentUserProvider.SESSION_USER_ACCOUNT_ID_KEY)
                instanceof Long userAccountId)) {
            return;
        }
        Object companyId = session.getAttribute(SessionCurrentUserProvider.SESSION_COMPANY_ID_KEY);
        Object userSessionId = session.getAttribute(USER_SESSION_ID_KEY);
        Instant now = clock.instant();
        boolean usable = companyId instanceof Long company && userSessionId instanceof String id
                && userSessionRepository.findByCompanyIdAndUserSessionId(company, id)
                        .filter(row -> row.getUserAccountId().equals(userAccountId) && row.isUsableAt(now))
                        .map(row -> {
                            if (row.getLastSeenAt().plus(LAST_SEEN_EVERY).isBefore(now)) {
                                row.seenAt(now);
                            }
                            return true;
                        })
                        .orElse(false);
        if (!usable) {
            session.invalidate();
        }
    }

    /** Sign out here: the row is revoked and the session ended. */
    @Transactional
    public void endCurrent(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }
        if (session.getAttribute(SessionCurrentUserProvider.SESSION_COMPANY_ID_KEY) instanceof Long companyId
                && session.getAttribute(USER_SESSION_ID_KEY) instanceof String userSessionId) {
            userSessionRepository.findByCompanyIdAndUserSessionId(companyId, userSessionId)
                    .ifPresent(row -> row.revoke(clock.instant()));
        }
        session.invalidate();
    }

    /** Every session of the user ends (password reset); audited with the count. */
    @Transactional
    public int revokeAll(Long companyId, Long userAccountId, String safeReason) {
        int revokedCount = userSessionRepository.revokeAllOfUser(companyId, userAccountId, clock.instant());
        companyContext.runAs(companyId, () -> auditService.recordAuditEvent(AuditEventType.SESSIONS_REVOKED,
                userAccountId, null, revokedCount + " session(s) (" + safeReason + ")"));
        return revokedCount;
    }

    @Transactional(readOnly = true)
    public List<UserSessionResponse> listOwnSessions(Long companyId, Long userAccountId, HttpServletRequest request) {
        String currentId = currentUserSessionId(request);
        Instant now = clock.instant();
        return userSessionRepository
                .findAllByCompanyIdAndUserAccountIdAndRevokedAtIsNullOrderByLastSeenAtDesc(companyId, userAccountId)
                .stream()
                .filter(row -> row.isUsableAt(now))
                .map(row -> new UserSessionResponse(row.getUserSessionId(), row.getSignInMethod().name(),
                        row.getUserAgent(), row.getCreatedAt(), row.getLastSeenAt(),
                        row.getUserSessionId().equals(currentId)))
                .toList();
    }

    /** Ends one of the caller's own sessions (404 for anything else). */
    @Transactional
    public void revokeOwnSession(Long companyId, Long userAccountId, String userSessionId) {
        UserSession row = userSessionRepository.findByCompanyIdAndUserSessionId(companyId, userSessionId)
                .filter(candidate -> candidate.getUserAccountId().equals(userAccountId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        row.revoke(clock.instant());
        auditService.recordAuditEvent(AuditEventType.SESSIONS_REVOKED, userAccountId, null, "1 session(s) (by user)");
    }

    /** Ends every other session of the caller ("sign out everywhere else"). */
    @Transactional
    public int revokeOtherSessions(Long companyId, Long userAccountId, HttpServletRequest request) {
        String currentId = currentUserSessionId(request);
        Instant now = clock.instant();
        List<UserSession> others = userSessionRepository
                .findAllByCompanyIdAndUserAccountIdAndRevokedAtIsNullOrderByLastSeenAtDesc(companyId, userAccountId)
                .stream().filter(row -> !row.getUserSessionId().equals(currentId)).toList();
        others.forEach(row -> row.revoke(now));
        auditService.recordAuditEvent(AuditEventType.SESSIONS_REVOKED, userAccountId, null,
                others.size() + " session(s) (other browsers, by user)");
        return others.size();
    }

    private static String currentUserSessionId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (String) session.getAttribute(USER_SESSION_ID_KEY);
    }

    private static String userAgentOf(HttpServletRequest request) {
        String userAgent = request.getHeader("User-Agent");
        if (userAgent == null) {
            return null;
        }
        String printable = userAgent.replaceAll("\\p{Cntrl}", "");
        return printable.length() <= USER_AGENT_LENGTH ? printable : printable.substring(0, USER_AGENT_LENGTH);
    }
}
