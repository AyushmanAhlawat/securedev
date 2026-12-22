package com.securedev.backend.githubwebhook;

/** Saves a verified delivery once and hands it to the background worker. */
public interface GithubWebhookDeliveryService {

    /**
     * Saves the delivery (status RECEIVED) and, after the commit, starts processing it.
     *
     * @return false if this delivery id was already received (GitHub redelivery): nothing is done again
     */
    boolean recordDelivery(String deliveryId, String eventType, byte[] rawRequestBody);
}
