package com.securedev.backend.onboarding;

import com.securedev.backend.auth.UserSessionService;
import com.securedev.backend.github.GithubUserAccessToken;
import com.securedev.backend.onboarding.OnboardingResponses.InstallationChoiceResponse;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Feature O4: the pending "Connect GitHub" of each sign-in session, in server memory ONLY (never the database, the
 * HTTP session or a log): at most 15 minutes, one per SecureDev session, gone on link, cancel, sign-out (the session
 * ends) or restart. It holds the GitHub App user access token after the user authorized.
 */
@Component
public class GithubConnectStore implements HttpSessionListener {

    static final Duration TIME_TO_LIVE = Duration.ofMinutes(15);

    /** One pending connect. Changed only through the store's owner (GithubConnectService), under its lock. */
    static final class PendingConnect {
        final Long companyId;
        final Long userAccountId;
        final String userSessionId;
        final String nonce;
        final Instant expiresAt;
        GithubUserAccessToken userAccessToken;
        Long githubUserId;
        String githubLogin;
        List<InstallationChoiceResponse> cachedInstallations;
        Instant cachedAt;

        PendingConnect(Long companyId, Long userAccountId, String userSessionId, String nonce, Instant expiresAt) {
            this.companyId = companyId;
            this.userAccountId = userAccountId;
            this.userSessionId = userSessionId;
            this.nonce = nonce;
            this.expiresAt = expiresAt;
        }

        boolean isAuthorized() {
            return userAccessToken != null;
        }

        boolean isExpiredAt(Instant now) {
            return !now.isBefore(expiresAt);
        }

        @Override
        public String toString() {
            return "PendingConnect[company=" + companyId + ", user=" + userAccountId + ", authorized=" + isAuthorized()
                    + "]";
        }
    }

    private final Map<String, PendingConnect> pendingByUserSession = new ConcurrentHashMap<>();

    /** A new connect replaces the session's earlier one; expired ones of any session are dropped. */
    void put(PendingConnect pendingConnect, Instant now) {
        pendingByUserSession.values().removeIf(pending -> pending.isExpiredAt(now));
        pendingByUserSession.put(pendingConnect.userSessionId, pendingConnect);
    }

    Optional<PendingConnect> find(String userSessionId) {
        return userSessionId == null ? Optional.empty() : Optional.ofNullable(pendingByUserSession.get(userSessionId));
    }

    void discard(String userSessionId) {
        if (userSessionId != null) {
            pendingByUserSession.remove(userSessionId);
        }
    }

    int size() {
        return pendingByUserSession.size();
    }

    /** Sign-out (or any end of the HTTP session) discards that session's connect and its token. */
    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        if (event.getSession().getAttribute(UserSessionService.USER_SESSION_ID_KEY) instanceof String userSessionId) {
            discard(userSessionId);
        }
    }
}
