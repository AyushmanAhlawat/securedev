package com.securedev.backend.githubwebhook;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GithubWebhookSignatureVerifierImplTest {

    private static final byte[] PUSH_BODY = "{\"ref\":\"refs/heads/main\"}".getBytes(StandardCharsets.UTF_8);

    private final GithubWebhookSignatureVerifier githubWebhookSignatureVerifier = new GithubWebhookSignatureVerifierImpl(
            new GithubWebhookProperties(GithubWebhookTestSigner.TEST_WEBHOOK_SECRET, 1024));

    @Test
    void validSignatureIsAccepted() {
        assertTrue(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY,
                GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY)));
    }

    @Test
    void wrongSecretOrChangedBodyIsRejected() {
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY,
                GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY, "some-other-secret")));

        byte[] changedBody = Arrays.copyOf(PUSH_BODY, PUSH_BODY.length);
        changedBody[changedBody.length - 2] = 'X';
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(changedBody,
                GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY)), "signature of the original body");
    }

    @Test
    void missingOrMalformedHeaderIsRejected() {
        String validHex = GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY).substring("sha256=".length());
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, null));
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, ""));
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, validHex), "no prefix");
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, "sha1=" + validHex), "old SHA-1 header");
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, "sha256=" + validHex.substring(2)), "too short");
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, "sha256=" + validHex + "00"), "too long");
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(PUSH_BODY, "sha256=" + "z".repeat(64)), "not hex");
        assertFalse(githubWebhookSignatureVerifier.isValidSignature(null, "sha256=" + validHex));
    }

    @Test
    void blankSecretRejectsEverything() {
        for (String blankSecret : new String[]{null, "", "   "}) {
            GithubWebhookSignatureVerifier unconfiguredVerifier =
                    new GithubWebhookSignatureVerifierImpl(new GithubWebhookProperties(blankSecret, 1024));
            // Neither a well-formed random signature nor one made with the real test secret gets through.
            assertFalse(unconfiguredVerifier.isValidSignature(PUSH_BODY, "sha256=" + "ab".repeat(32)));
            assertFalse(unconfiguredVerifier.isValidSignature(PUSH_BODY,
                    GithubWebhookTestSigner.signatureHeaderFor(PUSH_BODY)));
        }
    }
}
