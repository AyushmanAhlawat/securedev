package com.securedev.backend.onboarding;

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
 * Feature O4: the "state" sent to GitHub's authorize page and checked on the way back: company + user + the pending
 * connect's nonce + expiry (10 minutes), signed with the server's keyed hash. A state for another user, company,
 * connect (so another browser session) or time is refused.
 */
@Component
public class GithubInstallState {

    static final String PURPOSE = "github-connect-state";
    static final Duration TIME_TO_LIVE = Duration.ofMinutes(10);

    private final KeyedHasher keyedHasher;
    private final Clock clock;

    @Autowired
    public GithubInstallState(KeyedHasher keyedHasher) {
        this(keyedHasher, Clock.systemUTC());
    }

    GithubInstallState(KeyedHasher keyedHasher, Clock clock) {
        this.keyedHasher = keyedHasher;
        this.clock = clock;
    }

    public String issue(Long companyId, Long userAccountId, String nonce) {
        String payload = companyId + "." + userAccountId + "." + nonce + "."
                + clock.instant().plus(TIME_TO_LIVE).getEpochSecond();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8))
                + "." + keyedHasher.hash(PURPOSE, payload);
    }

    /** @return true only for an unexpired state this server signed for exactly this company, user and nonce */
    public boolean isValidFor(String state, Long companyId, Long userAccountId, String nonce) {
        return payloadOf(state).map(payload -> {
            String[] parts = payload.split("\\.");
            if (parts.length != 4) {
                return false;
            }
            try {
                return parts[0].equals(String.valueOf(companyId)) && parts[1].equals(String.valueOf(userAccountId))
                        && parts[2].equals(nonce)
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
