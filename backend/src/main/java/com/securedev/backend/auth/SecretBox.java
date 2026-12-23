package com.securedev.backend.auth;

import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

/** Feature O2: AES-256-GCM for secrets kept at rest (the TOTP secret): base64(nonce ‖ ciphertext+tag). */
@Component
public class SecretBox {

    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKeySpec key;
    private final SecureRandom secureRandom = new SecureRandom();

    public SecretBox(AuthKeys authKeys) {
        this.key = new SecretKeySpec(authKeys.encryptionKey(), "AES");
    }

    public String encrypt(byte[] plaintext) {
        byte[] nonce = new byte[NONCE_BYTES];
        secureRandom.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
            byte[] ciphertext = cipher.doFinal(plaintext);
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(nonce.length + ciphertext.length)
                    .put(nonce).put(ciphertext).array());
        } catch (GeneralSecurityException encryptionFailure) {
            throw new IllegalStateException("Encryption failed", encryptionFailure);
        }
    }

    /** @throws IllegalStateException if the value was changed or made with another key (no detail) */
    public byte[] decrypt(String sealed) {
        try {
            byte[] sealedBytes = Base64.getDecoder().decode(sealed);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealedBytes, 0, NONCE_BYTES));
            return cipher.doFinal(sealedBytes, NONCE_BYTES, sealedBytes.length - NONCE_BYTES);
        } catch (GeneralSecurityException | IllegalArgumentException decryptionFailure) {
            throw new IllegalStateException("A stored secret could not be read");
        }
    }
}
