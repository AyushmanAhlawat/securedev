package com.securedev.backend.auth;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Feature O2: the 5-minute, single-use step between "password ok" and "second factor ok". Kept in memory, by the
 * keyed hash of the ticket (the ticket itself is never kept). A login email code lives inside its ticket.
 */
@Component
public class MfaTicketStore {

    static final String PURPOSE = "mfa-ticket";
    private static final int TICKET_BYTES = 32;

    private final Map<String, MfaTicket> ticketsByHash = new ConcurrentHashMap<>();
    private final KeyedHasher keyedHasher;
    private final AuthProperties authProperties;
    private final Clock clock;

    public MfaTicketStore(KeyedHasher keyedHasher, AuthProperties authProperties) {
        this.keyedHasher = keyedHasher;
        this.authProperties = authProperties;
        this.clock = Clock.systemUTC();
    }

    /**
     * @param enrolmentOnly for an account without an authenticator: the ticket only allows proving the email address
     *                      (then authenticator set-up), never a sign-in
     * @return the ticket to give to the browser once
     */
    public String issue(Long companyId, Long userAccountId, boolean enrolmentOnly) {
        Instant now = clock.instant();
        ticketsByHash.values().removeIf(ticket -> !ticket.isValidAt(now));
        String ticket = keyedHasher.newToken(TICKET_BYTES);
        ticketsByHash.put(keyedHasher.hash(PURPOSE, ticket),
                new MfaTicket(companyId, userAccountId, enrolmentOnly, now.plus(authProperties.mfaTicketTimeToLive())));
        return ticket;
    }

    public Optional<MfaTicket> find(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        MfaTicket mfaTicket = ticketsByHash.get(keyedHasher.hash(PURPOSE, ticket));
        return mfaTicket != null && mfaTicket.isValidAt(clock.instant()) ? Optional.of(mfaTicket) : Optional.empty();
    }

    public void consume(String ticket) {
        ticketsByHash.remove(keyedHasher.hash(PURPOSE, ticket));
    }

    /** One ticket; changed under its own lock. */
    public static final class MfaTicket {
        private final Long companyId;
        private final Long userAccountId;
        private final boolean enrolmentOnly;
        private final Instant expiresAt;
        private int failedAttempts;
        private String emailCodeHash;
        private Instant emailCodeExpiresAt;
        private Instant emailCodeSentAt;
        private int emailCodesSent;

        MfaTicket(Long companyId, Long userAccountId, boolean enrolmentOnly, Instant expiresAt) {
            this.companyId = companyId;
            this.userAccountId = userAccountId;
            this.enrolmentOnly = enrolmentOnly;
            this.expiresAt = expiresAt;
        }

        synchronized boolean isValidAt(Instant now) {
            return now.isBefore(expiresAt);
        }

        /** @return the attempts used so far, this one included */
        synchronized int recordFailedAttempt() {
            return ++failedAttempts;
        }

        synchronized void setEmailCode(String codeHash, Instant sentAt, Instant expiresAt) {
            this.emailCodeHash = codeHash;
            this.emailCodeSentAt = sentAt;
            this.emailCodeExpiresAt = expiresAt.isBefore(this.expiresAt) ? expiresAt : this.expiresAt;
            this.emailCodesSent++;
        }

        synchronized String emailCodeHashValidAt(Instant now) {
            return emailCodeHash != null && now.isBefore(emailCodeExpiresAt) ? emailCodeHash : null;
        }

        synchronized Instant emailCodeSentAt() { return emailCodeSentAt; }
        synchronized int emailCodesSent() { return emailCodesSent; }
        public Long companyId() { return companyId; }
        public boolean enrolmentOnly() { return enrolmentOnly; }
        public Long userAccountId() { return userAccountId; }
    }
}
