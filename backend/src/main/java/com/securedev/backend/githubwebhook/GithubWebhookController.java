package com.securedev.backend.githubwebhook;

import com.securedev.backend.audit.AuditEventType;
import com.securedev.backend.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * GitHub calls this (no session, no CSRF token): every delivery must carry a valid HMAC signature.
 * Order matters: size limit → signature (on the raw bytes) → headers → work. Responses never echo input.
 */
@RestController
@RequestMapping(GithubWebhookController.GITHUB_WEBHOOK_PATH)
public class GithubWebhookController {

    public static final String GITHUB_WEBHOOK_PATH = "/api/v1/github/webhooks";

    private static final Pattern GITHUB_DELIVERY_ID_PATTERN = Pattern.compile("^[A-Za-z0-9-]{1,64}$");
    private static final Pattern GITHUB_EVENT_TYPE_PATTERN = Pattern.compile("^[a-z_]{1,64}$");
    private static final String PING_EVENT_TYPE = "ping";

    private final GithubWebhookSignatureVerifier githubWebhookSignatureVerifier;
    private final GithubWebhookDeliveryService githubWebhookDeliveryService;
    private final AuditService auditService;
    private final int maxPayloadBytes;

    public GithubWebhookController(GithubWebhookSignatureVerifier githubWebhookSignatureVerifier,
                                   GithubWebhookDeliveryService githubWebhookDeliveryService,
                                   AuditService auditService,
                                   GithubWebhookProperties githubWebhookProperties) {
        this.githubWebhookSignatureVerifier = githubWebhookSignatureVerifier;
        this.githubWebhookDeliveryService = githubWebhookDeliveryService;
        this.auditService = auditService;
        this.maxPayloadBytes = githubWebhookProperties.maxPayloadBytes();
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> receiveGithubWebhook(
            HttpServletRequest httpServletRequest,
            @RequestHeader(name = "X-Hub-Signature-256", required = false) String signatureHeaderValue,
            @RequestHeader(name = "X-GitHub-Delivery", required = false) String deliveryId,
            @RequestHeader(name = "X-GitHub-Event", required = false) String eventType) {
        byte[] rawRequestBody = readBoundedRequestBody(httpServletRequest);

        boolean deliveryIdIsValid = deliveryId != null && GITHUB_DELIVERY_ID_PATTERN.matcher(deliveryId).matches();
        if (!githubWebhookSignatureVerifier.isValidSignature(rawRequestBody, signatureHeaderValue)) {
            recordRejectedDelivery(signatureHeaderValue == null ? "missing signature" : "invalid signature",
                    deliveryIdIsValid ? deliveryId : null);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid webhook signature");
        }
        if (!deliveryIdIsValid || eventType == null || !GITHUB_EVENT_TYPE_PATTERN.matcher(eventType).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid webhook headers");
        }
        if (PING_EVENT_TYPE.equals(eventType)) {
            return ResponseEntity.ok(Map.of("status", "pong"));
        }
        if (!githubWebhookDeliveryService.recordDelivery(deliveryId, eventType, rawRequestBody)) {
            return ResponseEntity.ok(Map.of("status", "duplicate"));
        }
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("status", "accepted"));
    }

    /**
     * 413 before anything else: a declared length over the limit is refused unread, and an undeclared
     * (chunked) body is read only up to limit + 1 bytes, never fully into memory.
     */
    private byte[] readBoundedRequestBody(HttpServletRequest httpServletRequest) {
        if (httpServletRequest.getContentLengthLong() > maxPayloadBytes) {
            throw payloadTooLarge();
        }
        try (InputStream requestBodyStream = httpServletRequest.getInputStream()) {
            byte[] rawRequestBody = requestBodyStream.readNBytes(maxPayloadBytes + 1);
            if (rawRequestBody.length > maxPayloadBytes) {
                throw payloadTooLarge();
            }
            return rawRequestBody;
        } catch (IOException readFailure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the webhook body");
        }
    }

    private static ResponseStatusException payloadTooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Webhook payload too large");
    }

    /** Reason + delivery id only: never the body, the signature or other headers. */
    private void recordRejectedDelivery(String safeReason, String validDeliveryId) {
        auditService.recordSystemAuditEvent(AuditEventType.GITHUB_WEBHOOK_REJECTED,
                validDeliveryId == null ? safeReason : safeReason + " (delivery " + validDeliveryId + ")");
    }
}
