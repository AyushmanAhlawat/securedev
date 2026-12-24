package com.securedev.backend.githubwebhook;

/**
 * J4.4: rejected (unsigned / badly signed) deliveries are audited without letting spam fill the audit table: the first
 * few per minute get their own row, the rest one summary row with the count.
 */
public interface RejectedWebhookAuditor {

    /** @param safeReason fixed text; {@code validDeliveryId} a validated GitHub delivery id or null */
    void rejected(String safeReason, String validDeliveryId);
}
