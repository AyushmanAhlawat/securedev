package com.securedev.backend.auth;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Feature O2: how codes and tokens are stored and compared: HMAC-SHA256 with the server's hashing key, the purpose
 * mixed in (a code for one purpose never matches another), compared in constant time. Also makes random values.
 */
@Component
public class KeyedHasher {

    private final SecretKeySpec hashingKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public KeyedHasher(AuthKeys authKeys) {
        this.hashingKey = new SecretKeySpec(authKeys.hashingKey(), "HmacSHA256");
    }

    public String hash(String purpose, String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(hashingKey);
            mac.update(purpose.getBytes(StandardCharsets.UTF_8));
            mac.update((byte) 0);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException missingAlgorithm) {
            throw new IllegalStateException("HmacSHA256 is not available", missingAlgorithm);
        }
    }

    public boolean matches(String purpose, String value, String storedHash) {
        if (value == null || storedHash == null) {
            return false;
        }
        return MessageDigest.isEqual(hash(purpose, value).getBytes(StandardCharsets.US_ASCII),
                storedHash.getBytes(StandardCharsets.US_ASCII));
    }

    /** A 6-digit code, uniformly random. */
    public String newNumericCode() {
        return String.format("%06d", secureRandom.nextInt(1_000_000));
    }

    /** A URL-safe random token of the given strength. */
    public String newToken(int randomBytes) {
        byte[] bytes = new byte[randomBytes];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Recovery code "xxxx-xxxx-xx" (50 bits, no look-alike characters). */
    public String newRecoveryCode() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        StringBuilder code = new StringBuilder();
        for (int index = 0; index < 10; index++) {
            if (index == 4 || index == 8) {
                code.append('-');
            }
            code.append(alphabet.charAt(secureRandom.nextInt(alphabet.length())));
        }
        return code.toString();
    }

    SecureRandom secureRandom() {
        return secureRandom;
    }
}
