package com.securedev.backend.githubwebhook;

/** Checks that a webhook delivery really comes from GitHub (signed with our shared secret). */
public interface GithubWebhookSignatureVerifier {

    /**
     * @param rawRequestBody      the exact bytes received (never re-serialized JSON)
     * @param signatureHeaderValue the X-Hub-Signature-256 header, e.g. "sha256=&lt;64 hex&gt;"; may be null
     * @return true only for a valid signature; always false when no secret is configured
     */
    boolean isValidSignature(byte[] rawRequestBody, String signatureHeaderValue);
}
