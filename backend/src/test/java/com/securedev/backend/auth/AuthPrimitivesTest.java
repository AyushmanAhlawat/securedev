package com.securedev.backend.auth;

import com.securedev.backend.config.TooManyRequestsException;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HashSet;
import java.util.OptionalLong;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Feature O2: TOTP (RFC 6238 vectors, window, no replay), key checks, AES-GCM, keyed hashes, password policy. */
class AuthPrimitivesTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final AuthKeys AUTH_KEYS = new AuthKeys(properties(KEY));

    static AuthProperties properties(String totpKey) {
        return new AuthProperties(totpKey, "http://localhost:5173", Duration.ofDays(7), Duration.ofMinutes(5),
                Duration.ofMinutes(10), Duration.ofSeconds(60), 5, Duration.ofMinutes(30), 5, Duration.ofMinutes(15),
                20, 30);
    }

    @Test
    void totpMatchesTheRfc6238TestVectors() {
        byte[] rfcSecret = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        // RFC 6238 appendix B (SHA1, 8 digits); 6 digits are the last six.
        assertEquals("287082", Totp.codeAt(rfcSecret, Totp.stepAt(Instant.ofEpochSecond(59))));
        assertEquals("081804", Totp.codeAt(rfcSecret, Totp.stepAt(Instant.ofEpochSecond(1111111109))));
        assertEquals("050471", Totp.codeAt(rfcSecret, Totp.stepAt(Instant.ofEpochSecond(1111111111))));
        assertEquals("005924", Totp.codeAt(rfcSecret, Totp.stepAt(Instant.ofEpochSecond(1234567890))));
        assertEquals("279037", Totp.codeAt(rfcSecret, Totp.stepAt(Instant.ofEpochSecond(2000000000))));
    }

    @Test
    void totpAcceptsOneStepEitherSideAndNeverTheSameStepTwice() {
        byte[] secret = Totp.newSecret(new java.security.SecureRandom());
        Instant now = Instant.parse("2026-12-22T12:00:10Z");
        long step = Totp.stepAt(now);
        assertEquals(OptionalLong.of(step - 1), Totp.verify(secret, Totp.codeAt(secret, step - 1), now, null));
        assertEquals(OptionalLong.of(step + 1), Totp.verify(secret, Totp.codeAt(secret, step + 1), now, null));
        assertTrue(Totp.verify(secret, Totp.codeAt(secret, step - 2), now, null).isEmpty(), "outside the window");
        assertTrue(Totp.verify(secret, Totp.codeAt(secret, step), now, step).isEmpty(), "replay of a used step");
        assertTrue(Totp.verify(secret, Totp.codeAt(secret, step - 1), now, step).isEmpty(), "older than the last used");
        assertTrue(Totp.verify(secret, "12345", now, null).isEmpty());
        assertTrue(Totp.verify(secret, null, now, null).isEmpty());
    }

    @Test
    void otpauthUriCarriesIssuerLabelAndTheBase32Secret() {
        byte[] secret = new byte[Totp.SECRET_BYTES];
        String uri = Totp.otpauthUri("SecureDev", "acme-labs:owner@example.com", secret);
        assertTrue(uri.startsWith("otpauth://totp/SecureDev%3Aacme-labs%3Aowner%40example.com?secret="), uri);
        assertTrue(uri.contains("&issuer=SecureDev&algorithm=SHA1&digits=6&period=30"));
        assertArrayEquals(secret, Base32.decode(Base32.encode(secret)));
    }

    @Test
    void startUpFailsClearlyWithoutA32ByteBase64Key() {
        for (String badKey : new String[] {null, "", "not base64 !!", Base64.getEncoder().encodeToString(new byte[16])}) {
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> new AuthKeys(properties(badKey)));
            assertEquals(AuthKeys.KEY_MESSAGE, refused.getMessage());
        }
    }

    @Test
    void secretBoxRoundTripsAndRefusesATamperedValue() {
        SecretBox secretBox = new SecretBox(AUTH_KEYS);
        String sealed = secretBox.encrypt("totp-secret".getBytes(StandardCharsets.UTF_8));
        assertNotEquals(sealed, secretBox.encrypt("totp-secret".getBytes(StandardCharsets.UTF_8)), "fresh nonce");
        assertEquals("totp-secret", new String(secretBox.decrypt(sealed), StandardCharsets.UTF_8));
        byte[] tampered = Base64.getDecoder().decode(sealed);
        tampered[tampered.length - 1] ^= 1;
        assertThrows(IllegalStateException.class,
                () -> secretBox.decrypt(Base64.getEncoder().encodeToString(tampered)));
        SecretBox otherKey = new SecretBox(new AuthKeys(properties(
                Base64.getEncoder().encodeToString(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16,
                        17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32}))));
        assertThrows(IllegalStateException.class, () -> otherKey.decrypt(sealed));
    }

    @Test
    void keyedHashesDependOnPurposeAndCodesAreRandom() {
        KeyedHasher keyedHasher = new KeyedHasher(AUTH_KEYS);
        String hash = keyedHasher.hash("signup-email-code", "123456");
        assertTrue(keyedHasher.matches("signup-email-code", "123456", hash));
        assertFalse(keyedHasher.matches("login-email-code", "123456", hash), "another purpose never matches");
        assertFalse(keyedHasher.matches("signup-email-code", "123457", hash));
        assertEquals(64, hash.length());
        Set<String> recoveryCodes = new HashSet<>();
        for (int index = 0; index < 200; index++) {
            String recoveryCode = keyedHasher.newRecoveryCode();
            assertTrue(recoveryCode.matches("^[a-z2-9]{4}-[a-z2-9]{4}-[a-z2-9]{2}$"), recoveryCode);
            recoveryCodes.add(recoveryCode);
            assertTrue(keyedHasher.newNumericCode().matches("^\\d{6}$"));
        }
        assertEquals(200, recoveryCodes.size());
    }

    @Test
    void passwordPolicyNeeds12To128AndRefusesCommonOnes() {
        PasswordPolicy passwordPolicy = new PasswordPolicy();
        passwordPolicy.requireAcceptable("correct horse battery");
        assertEquals(PasswordPolicy.LENGTH_MESSAGE, assertThrows(ResponseStatusException.class,
                () -> passwordPolicy.requireAcceptable("short-pass1")).getReason());
        assertEquals(PasswordPolicy.LENGTH_MESSAGE, assertThrows(ResponseStatusException.class,
                () -> passwordPolicy.requireAcceptable("x".repeat(129))).getReason());
        assertEquals(PasswordPolicy.COMMON_MESSAGE, assertThrows(ResponseStatusException.class,
                () -> passwordPolicy.requireAcceptable("Password1234")).getReason());
    }

    @Test
    void rateLimiterAllowsTheLimitPerMinuteThen429WithRetryAfter() {
        java.util.concurrent.atomic.AtomicReference<Instant> now =
                new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-12-22T12:00:00Z"));
        AuthRateLimiter authRateLimiter = new AuthRateLimiter(new com.securedev.backend.sharedstate.InMemorySharedStateStore(new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        }));
        for (int attempt = 0; attempt < 3; attempt++) {
            authRateLimiter.acquire("login-ip:10.0.0.1", 3);
        }
        TooManyRequestsException tooMany = assertThrows(TooManyRequestsException.class,
                () -> authRateLimiter.acquire("login-ip:10.0.0.1", 3));
        assertEquals(60, tooMany.retryAfterSeconds());
        authRateLimiter.acquire("login-ip:10.0.0.2", 3); // another key is separate
        now.set(now.get().plusSeconds(61));
        authRateLimiter.acquire("login-ip:10.0.0.1", 3); // a new window
    }

    @Test
    void companySlugRules() {
        CompanyDetailsRules rules = new CompanyDetailsRules();
        assertTrue(rules.slugProblem("acme-labs").isEmpty());
        assertTrue(rules.slugProblem("ab").isPresent());
        assertTrue(rules.slugProblem("Acme").isPresent());
        assertTrue(rules.slugProblem("acme--labs").isPresent());
        assertTrue(rules.slugProblem("-acme").isPresent());
        assertTrue(rules.slugProblem("a".repeat(41)).isPresent());
        assertEquals("This short name is reserved", rules.slugProblem("admin").orElseThrow());
        assertEquals("acme-labs-inc", CompanyDetailsRules.suggestSlug("Acme Labs, Inc."));
        assertEquals("cafe-de-flore", CompanyDetailsRules.suggestSlug("Café de Flore"));
    }
}
