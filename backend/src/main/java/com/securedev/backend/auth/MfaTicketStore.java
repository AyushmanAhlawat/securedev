package com.securedev.backend.auth;

import com.securedev.backend.sharedstate.SharedStateStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Feature O2: the 5-minute, single-use step between "password ok" and "second factor ok", kept by the keyed hash of the
 * ticket (the ticket itself is never kept). A login email code lives inside its ticket. J3: in the shared store
 * ("mfa:&lt;hash&gt;", TTL = the ticket's rest), failed attempts counted atomically ("mfa-fail:&lt;hash&gt;"), and
 * {@link #consume} is a GETDEL: of two parallel correct answers only one signs in.
 */
@Component
public class MfaTicketStore {

    static final String PURPOSE = "mfa-ticket";
    private static final int TICKET_BYTES = 32;
    private static final String KEY = "mfa:";
    private static final String FAILED_KEY = "mfa-fail:";

    private final SharedStateStore sharedStateStore;
    private final KeyedHasher keyedHasher;
    private final AuthProperties authProperties;
    private final Clock clock;

    public MfaTicketStore(SharedStateStore sharedStateStore, KeyedHasher keyedHasher, AuthProperties authProperties) {
        this.sharedStateStore = sharedStateStore;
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
        String ticket = keyedHasher.newToken(TICKET_BYTES);
        MfaTicket mfaTicket = new MfaTicket(this, keyedHasher.hash(PURPOSE, ticket), companyId, userAccountId, enrolmentOnly,
                now.plus(authProperties.mfaTicketTimeToLive()));
        mfaTicket.save(now);
        return ticket;
    }

    public Optional<MfaTicket> find(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return Optional.empty();
        }
        String hash = keyedHasher.hash(PURPOSE, ticket);
        return sharedStateStore.get(KEY + hash).map(stored -> MfaTicket.parse(this, hash, stored))
                .filter(mfaTicket -> mfaTicket.isValidAt(clock.instant()));
    }

    /** @return true for exactly one caller while the ticket exists (GETDEL) */
    public boolean consume(String ticket) {
        String hash = keyedHasher.hash(PURPOSE, ticket);
        sharedStateStore.delete(FAILED_KEY + hash);
        return sharedStateStore.take(KEY + hash).isPresent();
    }

    /** One ticket; every change is written back to the store at once. */
    public static final class MfaTicket {
        private final MfaTicketStore store;
        private final String hash;
        private final Long companyId;
        private final Long userAccountId;
        private final boolean enrolmentOnly;
        private final Instant expiresAt;
        private String emailCodeHash;
        private Instant emailCodeExpiresAt;
        private Instant emailCodeSentAt;
        private int emailCodesSent;

        MfaTicket(MfaTicketStore store, String hash, Long companyId, Long userAccountId, boolean enrolmentOnly,
                  Instant expiresAt) {
            this.store = store;
            this.hash = hash;
            this.companyId = companyId;
            this.userAccountId = userAccountId;
            this.enrolmentOnly = enrolmentOnly;
            this.expiresAt = expiresAt;
        }

        boolean isValidAt(Instant now) {
            return now.isBefore(expiresAt);
        }

        /** @return the attempts used so far, this one included (atomic across instances) */
        int recordFailedAttempt() {
            Duration rest = Duration.between(store.clock.instant(), expiresAt);
            return (int) store.sharedStateStore.increment(FAILED_KEY + hash, rest.isNegative() || rest.isZero()
                    ? Duration.ofSeconds(1) : rest).count();
        }

        void setEmailCode(String codeHash, Instant sentAt, Instant expiresAt) {
            this.emailCodeHash = codeHash;
            this.emailCodeSentAt = sentAt;
            this.emailCodeExpiresAt = expiresAt.isBefore(this.expiresAt) ? expiresAt : this.expiresAt;
            this.emailCodesSent++;
            save(sentAt);
        }

        String emailCodeHashValidAt(Instant now) {
            return emailCodeHash != null && now.isBefore(emailCodeExpiresAt) ? emailCodeHash : null;
        }

        Instant emailCodeSentAt() { return emailCodeSentAt; }
        int emailCodesSent() { return emailCodesSent; }
        public Long companyId() { return companyId; }
        public boolean enrolmentOnly() { return enrolmentOnly; }
        public Long userAccountId() { return userAccountId; }

        private void save(Instant now) {
            Duration rest = Duration.between(now, expiresAt);
            if (!rest.isNegative() && !rest.isZero()) {
                store.sharedStateStore.put(KEY + hash, String.join("|", String.valueOf(companyId), String.valueOf(userAccountId),
                        String.valueOf(enrolmentOnly), String.valueOf(expiresAt.toEpochMilli()), emailCodeHash == null ? "" : emailCodeHash,
                        millis(emailCodeExpiresAt), millis(emailCodeSentAt), String.valueOf(emailCodesSent)), rest);
            }
        }

        private static String millis(Instant instant) {
            return instant == null ? "" : String.valueOf(instant.toEpochMilli());
        }

        private static Instant instant(String millis) {
            return millis.isEmpty() ? null : Instant.ofEpochMilli(Long.parseLong(millis));
        }

        static MfaTicket parse(MfaTicketStore store, String hash, String stored) {
            String[] fields = stored.split("\\|", -1);
            MfaTicket mfaTicket = new MfaTicket(store, hash, Long.valueOf(fields[0]), Long.valueOf(fields[1]),
                    Boolean.parseBoolean(fields[2]), Instant.ofEpochMilli(Long.parseLong(fields[3])));
            mfaTicket.emailCodeHash = fields[4].isEmpty() ? null : fields[4];
            mfaTicket.emailCodeExpiresAt = instant(fields[5]);
            mfaTicket.emailCodeSentAt = instant(fields[6]);
            mfaTicket.emailCodesSent = Integer.parseInt(fields[7]);
            return mfaTicket;
        }
    }
}
