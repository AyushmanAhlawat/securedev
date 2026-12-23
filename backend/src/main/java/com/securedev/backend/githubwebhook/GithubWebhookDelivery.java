package com.securedev.backend.githubwebhook;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * One webhook delivery from GitHub. Only ids and outcome are kept: never the payload, headers or signature.
 * The unique delivery id makes a redelivered (duplicate) delivery do its work only once.
 */
@Entity
@Table(
        name = "github_webhook_deliveries",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_github_webhook_delivery_id",
                columnNames = "delivery_id")
)
public class GithubWebhookDelivery {

    public static final int MAX_OUTCOME_REASON_LENGTH = 255;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "github_webhook_delivery_id")
    private Long githubWebhookDeliveryId;

    /** Feature O1: the company whose installation sent it (set from Feature O4; null for an unknown installation). */
    @Column(name = "company_id")
    private Long companyId;

    /** X-GitHub-Delivery header (validated: max 64, letters/digits/hyphen). */
    @Column(name = "delivery_id", nullable = false, length = 64)
    private String deliveryId;

    /** X-GitHub-Event header, e.g. "push". */
    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    /** Payload "action", e.g. "deleted"; null for push. Filled in by the worker. */
    @Column(name = "action", length = 64)
    private String action;

    @Column(name = "installation_id")
    private Long installationId;

    @Column(name = "repository_full_name", length = 201)
    private String repositoryFullName;

    // VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private GithubWebhookDeliveryStatus status;

    /** Why it ended as it did (processed, ignored or failed): safe, fixed text only (never git output or payload values). */
    @Column(name = "outcome_reason", length = MAX_OUTCOME_REASON_LENGTH)
    private String outcomeReason;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    /** Required by JPA. */
    protected GithubWebhookDelivery() {
    }

    public GithubWebhookDelivery(String deliveryId, String eventType) {
        this.deliveryId = deliveryId;
        this.eventType = eventType;
        this.status = GithubWebhookDeliveryStatus.RECEIVED;
    }

    @PrePersist
    void onCreate() {
        this.receivedAt = Instant.now();
    }

    /** Records the worker's outcome. */
    public void finish(GithubWebhookDeliveryStatus finalStatus, String safeReason) {
        this.status = finalStatus;
        this.outcomeReason = safeReason == null || safeReason.length() <= MAX_OUTCOME_REASON_LENGTH
                ? safeReason
                : safeReason.substring(0, MAX_OUTCOME_REASON_LENGTH);
        this.processedAt = Instant.now();
    }

    public void describeTarget(String action, Long installationId, String repositoryFullName) {
        this.action = action;
        this.installationId = installationId;
        this.repositoryFullName = repositoryFullName;
    }

    public Long getCompanyId() { return companyId; }
    public Long getGithubWebhookDeliveryId() { return githubWebhookDeliveryId; }
    public String getDeliveryId() { return deliveryId; }
    public String getEventType() { return eventType; }
    public String getAction() { return action; }
    public Long getInstallationId() { return installationId; }
    public String getRepositoryFullName() { return repositoryFullName; }
    public GithubWebhookDeliveryStatus getStatus() { return status; }
    public String getOutcomeReason() { return outcomeReason; }
    public Instant getReceivedAt() { return receivedAt; }
    public Instant getProcessedAt() { return processedAt; }
}
