package com.securedev.backend.auth;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.OptionalLong;

/**
 * Feature O2: RFC 6238 TOTP (HMAC-SHA1, 30-second steps, 6 digits), the settings every authenticator app uses.
 * A code is accepted for the current step ±1, and only for a step later than the last one used (no replay).
 */
public final class Totp {

    static final int SECRET_BYTES = 20;
    private static final long STEP_SECONDS = 30;
    private static final int DIGITS = 6;

    private Totp() {
    }

    static byte[] newSecret(SecureRandom secureRandom) {
        byte[] secret = new byte[SECRET_BYTES];
        secureRandom.nextBytes(secret);
        return secret;
    }

    static long stepAt(Instant instant) {
        return Math.floorDiv(instant.getEpochSecond(), STEP_SECONDS);
    }

    /** RFC 4226 HOTP for one time step. */
    static String codeAt(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return String.format("%0" + DIGITS + "d", binary % 1_000_000);
        } catch (GeneralSecurityException missingAlgorithm) {
            throw new IllegalStateException("HmacSHA1 is not available", missingAlgorithm);
        }
    }

    /**
     * @param lastUsedStep the last accepted step (null: none yet)
     * @return the step the code belongs to, if it is valid now and newer than the last used one
     */
    static OptionalLong verify(byte[] secret, String code, Instant now, Long lastUsedStep) {
        if (code == null || !code.matches("^\\d{6}$")) {
            return OptionalLong.empty();
        }
        long currentStep = stepAt(now);
        OptionalLong matchedStep = OptionalLong.empty();
        // Every window step is computed (no early exit): the time taken does not tell which step matched.
        for (long step = currentStep - 1; step <= currentStep + 1; step++) {
            if (java.security.MessageDigest.isEqual(codeAt(secret, step).getBytes(StandardCharsets.US_ASCII),
                    code.getBytes(StandardCharsets.US_ASCII)) && matchedStep.isEmpty()) {
                matchedStep = OptionalLong.of(step);
            }
        }
        if (matchedStep.isPresent() && lastUsedStep != null && matchedStep.getAsLong() <= lastUsedStep) {
            return OptionalLong.empty();
        }
        return matchedStep;
    }

    /** otpauth://totp/SecureDev:<slug>:<email>?secret=…&issuer=SecureDev&algorithm=SHA1&digits=6&period=30 */
    static String otpauthUri(String issuer, String accountLabel, byte[] secret) {
        String label = URLEncoder.encode(issuer + ":" + accountLabel, StandardCharsets.UTF_8).replace("+", "%20");
        return "otpauth://totp/" + label + "?secret=" + Base32.encode(secret)
                + "&issuer=" + URLEncoder.encode(issuer, StandardCharsets.UTF_8).replace("+", "%20")
                + "&algorithm=SHA1&digits=" + DIGITS + "&period=" + STEP_SECONDS;
    }
}
