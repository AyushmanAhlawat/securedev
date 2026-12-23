package com.securedev.backend.profile;

import com.securedev.backend.auth.KeyedHasher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Settings → Profile: the "state" for linking a GitHub identity: company + user + a keyed hash of the sign-in session
 * + expiry (10 minutes), signed under its own purpose, so a Connect GitHub state is never taken for it (or the other
 * way round) and a state from another session, user or time is refused.
 */
@Component
public class GithubIdentityLinkState {

    static final String PURPOSE = "github-identity-link-state";
    static final String SESSION_PURPOSE = "github-identity-link-session";
    static final Duration TIME_TO_LIVE = Duration.ofMinutes(10);

    private final KeyedHasher keyedHasher;
    private final Clock clock;

    @Autowired
    public GithubIdentityLinkState(KeyedHasher keyedHasher) {
        this(keyedHasher, Clock.systemUTC());
    }

    GithubIdentityLinkState(KeyedHasher keyedHasher, Clock clock) {
        this.keyedHasher = keyedHasher;
        this.clock = clock;
    }

    public String issue(Long companyId, Long userAccountId, String userSessionId) {
        String payload = companyId + "." + userAccountId + "." + keyedHasher.hash(SESSION_PURPOSE, userSessionId) + "."
                + clock.instant().plus(TIME_TO_LIVE).getEpochSecond();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + keyedHasher.hash(PURPOSE, payload);
    }

    /** @return true when this server signed the state for linking (whoever it was for; checked by isValidFor) */
    public boolean isLinkState(String state) {
        return payloadOf(state).isPresent();
    }

    /** @return true only for an unexpired link state for exactly this company, user and sign-in session */
    public boolean isValidFor(String state, Long companyId, Long userAccountId, String userSessionId) {
        return payloadOf(state).map(payload -> {
            String[] parts = payload.split("\\.");
            if (parts.length != 4) {
                return false;
            }
            try {
                return parts[0].equals(String.valueOf(companyId)) && parts[1].equals(String.valueOf(userAccountId))
                        && keyedHasher.matches(SESSION_PURPOSE, userSessionId, parts[2])
                        && clock.instant().isBefore(Instant.ofEpochSecond(Long.parseLong(parts[3])));
            } catch (NumberFormatException malformed) {
                return false;
            }
        }).orElse(false);
    }

    private Optional<String> payloadOf(String state) {
        if (state == null || state.length() > 512) {
            return Optional.empty();
        }
        int separator = state.lastIndexOf('.');
        if (separator <= 0) {
            return Optional.empty();
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(state.substring(0, separator)),
                    StandardCharsets.UTF_8);
            return keyedHasher.matches(PURPOSE, payload, state.substring(separator + 1))
                    ? Optional.of(payload) : Optional.empty();
        } catch (IllegalArgumentException notBase64) {
            return Optional.empty();
        }
    }
}
