package com.securedev.backend.githubwebhook;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/** Test helper: signs bodies like GitHub does. The secret matches src/test/resources/application.properties. */
final class GithubWebhookTestSigner {

    static final String TEST_WEBHOOK_SECRET = "test-webhook-secret-not-real";

    private GithubWebhookTestSigner() {
    }

    static String signatureHeaderFor(byte[] rawRequestBody) {
        return signatureHeaderFor(rawRequestBody, TEST_WEBHOOK_SECRET);
    }

    static String signatureHeaderFor(byte[] rawRequestBody, String webhookSecret) {
        try {
            Mac hmacSha256 = Mac.getInstance("HmacSHA256");
            hmacSha256.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(hmacSha256.doFinal(rawRequestBody));
        } catch (GeneralSecurityException cryptoException) {
            throw new IllegalStateException(cryptoException);
        }
    }
}
