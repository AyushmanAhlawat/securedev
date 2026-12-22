package com.securedev.backend.githubwebhook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Component
public class GithubWebhookSignatureVerifierImpl implements GithubWebhookSignatureVerifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubWebhookSignatureVerifierImpl.class);
    private static final String HMAC_SHA256_ALGORITHM = "HmacSHA256";
    private static final String SIGNATURE_PREFIX = "sha256=";
    private static final Pattern SIGNATURE_HEADER_PATTERN = Pattern.compile("^sha256=[0-9a-f]{64}$");

    /** Null when no secret is configured: then nothing is ever accepted (never unsigned deliveries). */
    private final SecretKeySpec webhookSecretKey;

    public GithubWebhookSignatureVerifierImpl(GithubWebhookProperties githubWebhookProperties) {
        String webhookSecret = githubWebhookProperties.secret();
        if (webhookSecret == null || webhookSecret.isBlank()) {
            this.webhookSecretKey = null;
            LOGGER.warn("GitHub webhook secret is not configured: every webhook delivery will be rejected");
        } else {
            this.webhookSecretKey = new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8),
                    HMAC_SHA256_ALGORITHM);
        }
    }

    @Override
    public boolean isValidSignature(byte[] rawRequestBody, String signatureHeaderValue) {
        if (webhookSecretKey == null || rawRequestBody == null || signatureHeaderValue == null
                || !SIGNATURE_HEADER_PATTERN.matcher(signatureHeaderValue).matches()) {
            return false;
        }
        byte[] receivedSignature = HexFormat.of().parseHex(signatureHeaderValue.substring(SIGNATURE_PREFIX.length()));
        // Constant-time comparison: timing never reveals how many bytes matched.
        return MessageDigest.isEqual(computeSignature(rawRequestBody), receivedSignature);
    }

    private byte[] computeSignature(byte[] rawRequestBody) {
        try {
            Mac hmacSha256 = Mac.getInstance(HMAC_SHA256_ALGORITHM);
            hmacSha256.init(webhookSecretKey);
            return hmacSha256.doFinal(rawRequestBody);
        } catch (GeneralSecurityException cryptoException) {
            throw new IllegalStateException("HmacSHA256 is not available", cryptoException);
        }
    }
}
