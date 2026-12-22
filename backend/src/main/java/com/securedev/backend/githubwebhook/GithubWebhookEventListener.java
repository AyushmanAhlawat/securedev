package com.securedev.backend.githubwebhook;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Starts processing only after the delivery row is committed (so the worker can see it), and turns a
 * full queue into FAILED instead of an error on the already-answered request.
 */
@Component
public class GithubWebhookEventListener {

    private static final Logger LOGGER = LoggerFactory.getLogger(GithubWebhookEventListener.class);

    private final GithubWebhookProcessingService githubWebhookProcessingService;

    public GithubWebhookEventListener(GithubWebhookProcessingService githubWebhookProcessingService) {
        this.githubWebhookProcessingService = githubWebhookProcessingService;
    }

    /** Hands the work to the bounded background pool; returns immediately. */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onGithubWebhookReceived(GithubWebhookReceivedEvent githubWebhookReceivedEvent) {
        try {
            githubWebhookProcessingService.processDelivery(githubWebhookReceivedEvent);
        } catch (TaskRejectedException queueFullException) {
            LOGGER.warn("Webhook queue is full; delivery {} marked FAILED", githubWebhookReceivedEvent.deliveryId());
            githubWebhookProcessingService.markDeliveryFailed(githubWebhookReceivedEvent.deliveryId(),
                    "processing queue full (redeliver from GitHub to retry)");
        }
    }
}
