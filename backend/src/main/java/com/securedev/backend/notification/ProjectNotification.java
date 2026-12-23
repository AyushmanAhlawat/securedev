package com.securedev.backend.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * One item of a project's feed. MAIN_UPDATED is unique per (project, new commit), so a redelivered push or
 * two refreshes of the same commit never create a second one. Never holds file names or file content.
 */
@Entity
@Table(
        name = "project_notifications",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_notification_project_type_commit",
                columnNames = {"shared_project_id", "notification_type", "new_commit_id"}),
        indexes = {
                @Index(name = "idx_project_notification_created_at", columnList = "created_at"),
                @Index(name = "idx_project_notification_company_project", columnList = "company_id, shared_project_id, project_notification_id")
        }
)
public class ProjectNotification {

    public static final int MAX_TITLE_LENGTH = 120;
    public static final int MAX_BODY_LENGTH = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_notification_id")
    private Long projectNotificationId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    // VARCHAR, not a MySQL enum: ddl-auto=update could not add new values to an enum column later.
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "notification_type", nullable = false, length = 20)
    private ProjectNotificationType notificationType;

    @Column(name = "title", nullable = false, length = MAX_TITLE_LENGTH)
    private String title;

    /** Announcements only: plain text from the owner. Null for MAIN_UPDATED (no commit messages, no names). */
    /** Announcements only: BREAKING, RELEASE or NOTICE. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "category", length = 20)
    private AnnouncementCategory category;

    @Column(name = "body", length = MAX_BODY_LENGTH)
    private String body;

    /** MAIN_UPDATED: the default branch's new commit (40 hex). Null for announcements. */
    @Column(name = "new_commit_id", length = 40)
    private String newCommitId;

    @Column(name = "commit_count")
    private Integer commitCount;

    @Column(name = "total_changed_files")
    private Integer totalChangedFiles;

    /** Null = the system (webhook). */
    @Column(name = "created_by_user_account_id")
    private Long createdByUserAccountId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected ProjectNotification() {
    }

    /** Counts may be null when the mirror could not count them. */
    public static ProjectNotification defaultBranchUpdated(Long companyId, Long sharedProjectId, String title, String newCommitId,
                                                           Integer commitCount, Integer totalChangedFiles) {
        ProjectNotification projectNotification = new ProjectNotification();
        projectNotification.companyId = companyId;
        projectNotification.sharedProjectId = sharedProjectId;
        projectNotification.notificationType = ProjectNotificationType.MAIN_UPDATED;
        projectNotification.title = title;
        projectNotification.newCommitId = newCommitId;
        projectNotification.commitCount = commitCount;
        projectNotification.totalChangedFiles = totalChangedFiles;
        return projectNotification;
    }

    public static ProjectNotification announcement(Long companyId, Long sharedProjectId, AnnouncementCategory category,
                                                   String title, String body, Long createdByUserAccountId) {
        ProjectNotification projectNotification = new ProjectNotification();
        projectNotification.companyId = companyId;
        projectNotification.sharedProjectId = sharedProjectId;
        projectNotification.notificationType = ProjectNotificationType.ANNOUNCEMENT;
        projectNotification.category = category;
        projectNotification.title = title;
        projectNotification.body = body;
        projectNotification.createdByUserAccountId = createdByUserAccountId;
        return projectNotification;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public Long getCompanyId() { return companyId; }
    public Long getProjectNotificationId() { return projectNotificationId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public ProjectNotificationType getNotificationType() { return notificationType; }
    public String getTitle() { return title; }
    public AnnouncementCategory getCategory() { return category; }
    public String getBody() { return body; }
    public String getNewCommitId() { return newCommitId; }
    public Integer getCommitCount() { return commitCount; }
    public Integer getTotalChangedFiles() { return totalChangedFiles; }
    public Long getCreatedByUserAccountId() { return createdByUserAccountId; }
    public Instant getCreatedAt() { return createdAt; }
}
