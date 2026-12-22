package com.securedev.backend.githubwebhook;

/** Does the work for a verified, saved webhook delivery (in the background) and records the outcome. */
public interface GithubWebhookProcessingService {

    /** Runs on the githubWebhookExecutor. Never throws: every outcome ends up on the delivery row. */
    void processDelivery(GithubWebhookReceivedEvent githubWebhookReceivedEvent);

    /** E.g. the worker queue was full; GitHub's "Redeliver" can retry later. */
    void markDeliveryFailed(String deliveryId, String safeFailureReason);
}
