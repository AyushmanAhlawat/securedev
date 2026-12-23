package com.securedev.backend.auth;

import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/**
 * Feature O2: the keys derived from SECUREDEV_TOTP_KEY. Start-up fails with a clear message when the value is missing
 * or not 32 bytes of base64. One key encrypts TOTP secrets, another keys the hashes of codes and tokens (so a copy of
 * the database alone cannot test guesses).
 */
@Component
public class AuthKeys {

    static final String KEY_MESSAGE = "SECUREDEV_TOTP_KEY must be set to 32 random bytes in base64 "
            + "(for example: openssl rand -base64 32)";

    private final byte[] encryptionKey;
    private final byte[] hashingKey;

    public AuthKeys(AuthProperties authProperties) {
        byte[] masterKey = decode(authProperties.totpKey());
        this.encryptionKey = derive(masterKey, "securedev totp-secret encryption");
        this.hashingKey = derive(masterKey, "securedev code and token hashing");
    }

    byte[] encryptionKey() {
        return encryptionKey.clone();
    }

    byte[] hashingKey() {
        return hashingKey.clone();
    }

    private static byte[] decode(String base64Key) {
        if (base64Key == null || base64Key.isBlank()) {
            throw new IllegalStateException(KEY_MESSAGE);
        }
        try {
            byte[] masterKey = Base64.getDecoder().decode(base64Key.strip());
            if (masterKey.length != 32) {
                throw new IllegalStateException(KEY_MESSAGE);
            }
            return masterKey;
        } catch (IllegalArgumentException notBase64) {
            throw new IllegalStateException(KEY_MESSAGE);
        }
    }

    /** HMAC-SHA256(master, purpose): independent keys for independent uses. */
    private static byte[] derive(byte[] masterKey, String purpose) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(masterKey, "HmacSHA256"));
            return mac.doFinal(purpose.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException missingAlgorithm) {
            throw new IllegalStateException("HmacSHA256 is not available", missingAlgorithm);
        }
    }
}
