package com.securedev.backend.preview;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Component
public class PreviewAccessStoreImpl implements PreviewAccessStore {

    private static final int RANDOM_BYTES = 32;
    /** 32 bytes → 43 base64url characters without padding. */
    private static final Pattern TOKEN_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final int MAX_OUTSTANDING_TICKETS = 10_000;
    private static final int MAX_COOKIES = 10_000;

    private final PreviewProperties previewProperties;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();
    /** SHA-256 (hex) → what it allows. The ticket / cookie value itself is never kept. */
    private final Map<String, Entry> ticketsByHash = new ConcurrentHashMap<>();
    private final Map<String, Entry> cookiesByHash = new ConcurrentHashMap<>();

    @Autowired
    public PreviewAccessStoreImpl(PreviewProperties previewProperties) {
        this(previewProperties, Clock.systemUTC());
    }

    PreviewAccessStoreImpl(PreviewProperties previewProperties, Clock clock) {
        this.previewProperties = previewProperties;
        this.clock = clock;
    }

    @Override
    public String issueTicket(PreviewGrant previewGrant) {
        return issue(ticketsByHash, MAX_OUTSTANDING_TICKETS, previewGrant, previewProperties.ticketTimeToLive());
    }

    @Override
    public Optional<PreviewGrant> redeemTicket(String ticket) {
        if (ticket == null || !TOKEN_PATTERN.matcher(ticket).matches()) {
            return Optional.empty();
        }
        // remove() makes it single use, even when two requests race with the same ticket.
        Entry entry = ticketsByHash.remove(sha256Hex(ticket));
        if (entry == null || !clock.instant().isBefore(entry.expiresAt())) {
            return Optional.empty();
        }
        return Optional.of(entry.previewGrant());
    }

    @Override
    public String issueCookie(PreviewGrant previewGrant) {
        return issue(cookiesByHash, MAX_COOKIES, previewGrant, previewProperties.cookieMaxAge());
    }

    @Override
    public Optional<PreviewCookie> findCookie(String cookieValue) {
        if (cookieValue == null || !TOKEN_PATTERN.matcher(cookieValue).matches()) {
            return Optional.empty();
        }
        Entry entry = cookiesByHash.get(sha256Hex(cookieValue));
        if (entry == null || !clock.instant().isBefore(entry.expiresAt())) {
            return Optional.empty();
        }
        return Optional.of(new PreviewCookie(entry.previewGrant(), entry.turnedOff()));
    }

    @Override
    public void revokePreview(String previewId) {
        ticketsByHash.values().removeIf(entry -> entry.previewGrant().previewId().equals(previewId));
        cookiesByHash.values().removeIf(entry -> entry.previewGrant().previewId().equals(previewId) && !entry.turnedOff());
    }

    @Override
    public void markProjectTurnedOff(Long sharedProjectId) {
        ticketsByHash.values().removeIf(entry -> entry.previewGrant().sharedProjectId().equals(sharedProjectId));
        cookiesByHash.replaceAll((hash, entry) -> entry.previewGrant().sharedProjectId().equals(sharedProjectId)
                ? new Entry(entry.previewGrant(), entry.expiresAt(), true) : entry);
    }

    @Override
    public void forgetTurnedOffProject(Long sharedProjectId) {
        cookiesByHash.values().removeIf(entry -> entry.turnedOff()
                && entry.previewGrant().sharedProjectId().equals(sharedProjectId));
    }

    private String issue(Map<String, Entry> entriesByHash, int maxEntries, PreviewGrant previewGrant,
                         java.time.Duration timeToLive) {
        Instant now = clock.instant();
        entriesByHash.values().removeIf(entry -> !now.isBefore(entry.expiresAt()));
        if (entriesByHash.size() >= maxEntries) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many preview requests. Please try again.");
        }
        byte[] randomBytes = new byte[RANDOM_BYTES];
        secureRandom.nextBytes(randomBytes);
        String value = Base64.getUrlEncoder().withoutPadding().encodeToString(randomBytes);
        entriesByHash.put(sha256Hex(value), new Entry(previewGrant, now.plus(timeToLive), false));
        return value;
    }

    private static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is not available", impossible);
        }
    }

    private record Entry(PreviewGrant previewGrant, Instant expiresAt, boolean turnedOff) {
    }
}
