package com.securedev.backend.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/** Everything in this project up to (and including) lastReadNotificationId is read by this user. */
@Entity
@Table(
        name = "user_notification_read_markers",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_user_notification_read_marker_user_project",
                columnNames = {"user_account_id", "shared_project_id"})
)
public class UserNotificationReadMarker {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_notification_read_marker_id")
    private Long userNotificationReadMarkerId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "user_account_id", nullable = false)
    private Long userAccountId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @Column(name = "last_read_notification_id", nullable = false)
    private Long lastReadNotificationId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected UserNotificationReadMarker() {
    }

    public UserNotificationReadMarker(Long companyId, Long userAccountId, Long sharedProjectId) {
        this.companyId = companyId;
        this.userAccountId = userAccountId;
        this.sharedProjectId = sharedProjectId;
        this.lastReadNotificationId = 0L;
    }

    @PrePersist
    @PreUpdate
    void onSave() {
        this.updatedAt = Instant.now();
    }

    /** Only ever moves forward. */
    public void markReadUpTo(Long notificationId) {
        if (notificationId > lastReadNotificationId) {
            this.lastReadNotificationId = notificationId;
        }
    }

    public Long getCompanyId() { return companyId; }
    public Long getUserAccountId() { return userAccountId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public Long getLastReadNotificationId() { return lastReadNotificationId; }
}
