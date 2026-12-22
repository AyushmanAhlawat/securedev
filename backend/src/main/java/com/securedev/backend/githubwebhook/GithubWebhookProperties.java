package com.securedev.backend.githubwebhook;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * GitHub webhook settings from {@code github.webhook.*}. The secret comes from the
 * GITHUB_WEBHOOK_SECRET env var; never log or return it.
 *
 * @param secret          shared secret GitHub signs every delivery with; blank = every delivery is rejected
 * @param maxPayloadBytes larger deliveries are refused with 413 before anything else is done
 */
@ConfigurationProperties(prefix = "github.webhook")
public record GithubWebhookProperties(
        String secret,
        @DefaultValue("1048576") int maxPayloadBytes
) {

    /** Never print the secret, even by accident (e.g. a debug log of this object). */
    @Override
    public String toString() {
        return "GithubWebhookProperties[secret=" + (secret == null || secret.isBlank() ? "<not set>" : "<set>")
                + ", maxPayloadBytes=" + maxPayloadBytes + "]";
    }
}
