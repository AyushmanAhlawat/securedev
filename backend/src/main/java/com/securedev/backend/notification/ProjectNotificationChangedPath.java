package com.securedev.backend.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * One path changed by a MAIN_UPDATED notification's commits. SERVER-SIDE ONLY: used to count "files changed in
 * YOUR folder" per caller; never returned by any API.
 */
@Entity
@Table(
        name = "project_notification_changed_paths",
        indexes = @Index(name = "idx_notification_changed_path_notification", columnList = "project_notification_id")
)
public class ProjectNotificationChangedPath {

    public static final int MAX_PATH_LENGTH = 1000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_notification_changed_path_id")
    private Long projectNotificationChangedPathId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "project_notification_id", nullable = false)
    private Long projectNotificationId;

    @Column(name = "changed_path", nullable = false, length = MAX_PATH_LENGTH)
    private String changedPath;

    /** Required by JPA. */
    protected ProjectNotificationChangedPath() {
    }

    public ProjectNotificationChangedPath(Long companyId, Long projectNotificationId, String changedPath) {
        this.companyId = companyId;
        this.projectNotificationId = projectNotificationId;
        this.changedPath = changedPath;
    }

    public Long getCompanyId() { return companyId; }
    public Long getProjectNotificationId() { return projectNotificationId; }
    public String getChangedPath() { return changedPath; }

    @Override
    public String toString() {
        return "ProjectNotificationChangedPath[" + projectNotificationId + "]";
    }
}
