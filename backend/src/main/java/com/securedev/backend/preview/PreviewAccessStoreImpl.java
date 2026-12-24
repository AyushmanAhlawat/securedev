package com.securedev.backend.preview;

import com.securedev.backend.sharedstate.SharedStateStore;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * J3: tickets and cookies in the shared store by SHA-256 ("pv-ticket:", "pv-cookie:"; TTL = their lifetime; a ticket
 * is redeemed with GETDEL). Revocation never scans: a closed preview gets "pv-revoked:&lt;previewId&gt;", and turning a
 * project's preview off raises its epoch ("pv-epoch:&lt;project&gt;") while "pv-off:&lt;project&gt;" says it is off:
 * a cookie from an older epoch is 403 while off, unknown (404) once preview is on again. The outstanding caps are
 * counted per lifetime window.
 */
@Component
public class PreviewAccessStoreImpl implements PreviewAccessStore {

    private static final int RANDOM_BYTES = 32;
    /** 32 bytes → 43 base64url characters without padding. */
    private static final Pattern TOKEN_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final int MAX_OUTSTANDING_TICKETS = 10_000;
    private static final int MAX_COOKIES = 10_000;

    private final PreviewProperties previewProperties;
    private final SharedStateStore sharedStateStore;
    private final SecureRandom secureRandom = new SecureRandom();

    public PreviewAccessStoreImpl(PreviewProperties previewProperties, SharedStateStore sharedStateStore) {
        this.previewProperties = previewProperties;
        this.sharedStateStore = sharedStateStore;
    }

    @Override
    public String issueTicket(PreviewGrant previewGrant) {
        return issue("pv-ticket:", MAX_OUTSTANDING_TICKETS, previewGrant, previewProperties.ticketTimeToLive());
    }

    @Override
    public Optional<PreviewGrant> redeemTicket(String ticket) {
        if (ticket == null || !TOKEN_PATTERN.matcher(ticket).matches()) {
            return Optional.empty();
        }
        // GETDEL makes it single use, even when two requests (on two instances) race with the same ticket.
        return sharedStateStore.take("pv-ticket:" + sha256Hex(ticket)).map(Stored::parse)
                .filter(stored -> stored.epoch().equals(epoch(stored.grant().sharedProjectId())))
                .filter(stored -> !revoked(stored.grant().previewId()))
                .map(Stored::grant);
    }

    @Override
    public String issueCookie(PreviewGrant previewGrant) {
        return issue("pv-cookie:", MAX_COOKIES, previewGrant, previewProperties.cookieMaxAge());
    }

    @Override
    public Optional<PreviewCookie> findCookie(String cookieValue) {
        if (cookieValue == null || !TOKEN_PATTERN.matcher(cookieValue).matches()) {
            return Optional.empty();
        }
        return sharedStateStore.get("pv-cookie:" + sha256Hex(cookieValue)).map(Stored::parse).flatMap(stored -> {
            Long project = stored.grant().sharedProjectId();
            if (!stored.epoch().equals(epoch(project))) {
                return sharedStateStore.get("pv-off:" + project).isPresent()
                        ? Optional.of(new PreviewCookie(stored.grant(), true)) : Optional.empty();
            }
            return revoked(stored.grant().previewId()) ? Optional.empty() : Optional.of(new PreviewCookie(stored.grant(), false));
        });
    }

    @Override
    public void revokePreview(String previewId) {
        sharedStateStore.put("pv-revoked:" + previewId, "1", previewProperties.cookieMaxAge());
    }

    @Override
    public void markProjectTurnedOff(Long sharedProjectId) {
        sharedStateStore.increment("pv-epoch:" + sharedProjectId, previewProperties.cookieMaxAge());
        sharedStateStore.put("pv-off:" + sharedProjectId, "1", previewProperties.cookieMaxAge());
    }

    @Override
    public void forgetTurnedOffProject(Long sharedProjectId) {
        sharedStateStore.delete("pv-off:" + sharedProjectId);
    }

    private String issue(String kind, int maxEntries, PreviewGrant previewGrant, Duration timeToLive) {
        if (sharedStateStore.increment(kind + "issued", timeToLive).count() > maxEntries) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many preview requests. Please try again.");
        }
        byte[] randomBytes = new byte[RANDOM_BYTES];
        secureRandom.nextBytes(randomBytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        String epoch = epoch(previewGrant.sharedProjectId());
        if (!"0".equals(epoch)) { // the epoch must outlive every cookie issued in it
            sharedStateStore.put("pv-epoch:" + previewGrant.sharedProjectId(), epoch, previewProperties.cookieMaxAge());
        }
        sharedStateStore.put(kind + sha256Hex(value), new Stored(previewGrant, epoch).format(), timeToLive);
        return value;
    }

    private String epoch(Long sharedProjectId) {
        return sharedStateStore.get("pv-epoch:" + sharedProjectId).orElse("0");
    }

    private boolean revoked(String previewId) {
        return sharedStateStore.get("pv-revoked:" + previewId).isPresent();
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }

    /** previewId|companyId|userAccountId|workspaceId|sharedProjectId|port|epoch (ids and a port only). */
    private record Stored(PreviewGrant grant, String epoch) {
        String format() {
            return String.join("|", grant.previewId(), String.valueOf(grant.companyId()), String.valueOf(grant.userAccountId()),
                    grant.workspaceId(), String.valueOf(grant.sharedProjectId()), String.valueOf(grant.port()), epoch);
        }

        static Stored parse(String stored) {
            String[] fields = stored.split("\\|", -1);
            return new Stored(new PreviewGrant(fields[0], Long.valueOf(fields[1]), Long.valueOf(fields[2]), fields[3],
                    Long.valueOf(fields[4]), Integer.parseInt(fields[5])), fields[6]);
        }
    }
}
