package com.securedev.backend.alert;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Home dashboard: one alert for one person. Fixed, safe text only (names and project names at most; never file paths,
 * content, emails, tokens); the link is a page of the app, never another user's file.
 */
@Entity
@Table(name = "user_alerts")
public class Alert {

    static final int MAX_TITLE_LENGTH = 200;
    static final int MAX_BODY_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "alert_id")
    private Long alertId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "recipient_user_account_id", nullable = false, updatable = false)
    private Long recipientUserAccountId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "alert_type", nullable = false, length = 40)
    private AlertType alertType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "severity", nullable = false, length = 10)
    private AlertSeverity severity;

    @Column(name = "title", nullable = false, length = MAX_TITLE_LENGTH)
    private String title;

    @Column(name = "body", length = MAX_BODY_LENGTH)
    private String body;

    @Column(name = "link_route", length = 200)
    private String linkRoute;

    @Column(name = "shared_project_id")
    private Long sharedProjectId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    /** Feature M: the message this row delivers; null = a system alert (its text is on the row). */
    @Column(name = "message_id", updatable = false)
    private Long messageId;

    /** Required by JPA. */
    protected Alert() {
    }

    public Alert(Long companyId, Long recipientUserAccountId, AlertType alertType, String title, String body,
                 String linkRoute, Long sharedProjectId, Instant createdAt) {
        this.companyId = companyId;
        this.recipientUserAccountId = recipientUserAccountId;
        this.alertType = alertType;
        this.severity = alertType.severity();
        this.title = cut(title, MAX_TITLE_LENGTH);
        this.body = body == null ? null : cut(body, MAX_BODY_LENGTH);
        this.linkRoute = linkRoute;
        this.sharedProjectId = sharedProjectId;
        this.createdAt = createdAt;
    }

    /** Feature M: one recipient's inbox row for a message (the subject as title; the body stays in the message). */
    public static Alert delivery(Long companyId, Long recipientUserAccountId, Long messageId, AlertSeverity level,
                                 String subject, Long sharedProjectId, String linkRoute, Instant createdAt) {
        Alert row = new Alert(companyId, recipientUserAccountId, AlertType.MESSAGE, subject, null, linkRoute,
                sharedProjectId, createdAt);
        row.severity = level;
        row.messageId = messageId;
        return row;
    }

    public Long getMessageId() { return messageId; }

    public void markRead(Instant now) {
        if (readAt == null) {
            readAt = now;
        }
    }

    private static String cut(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength);
    }

    public Long getAlertId() { return alertId; }
    public Long getCompanyId() { return companyId; }
    public Long getRecipientUserAccountId() { return recipientUserAccountId; }
    public AlertType getAlertType() { return alertType; }
    public AlertSeverity getSeverity() { return severity; }
    public String getTitle() { return title; }
    public String getBody() { return body; }
    public String getLinkRoute() { return linkRoute; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getReadAt() { return readAt; }
}
