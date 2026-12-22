package com.securedev.backend.githubwebhook;

/**
 * Published (in the same transaction that saved the delivery row) when a verified delivery arrives.
 * The raw body lives only in memory until the worker parses it: it is never stored or logged.
 *
 * @param deliveryId     X-GitHub-Delivery (already validated)
 * @param eventType      X-GitHub-Event (already validated), e.g. "push"
 * @param rawRequestBody the signed JSON bytes
 */
public record GithubWebhookReceivedEvent(
        String deliveryId,
        String eventType,
        byte[] rawRequestBody
) {

    /** Never print the payload (e.g. in a debug log of this event). */
    @Override
    public String toString() {
        return "GithubWebhookReceivedEvent[deliveryId=" + deliveryId + ", eventType=" + eventType + "]";
    }
}
