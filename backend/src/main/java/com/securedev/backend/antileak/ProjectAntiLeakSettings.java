package com.securedev.backend.antileak;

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

/**
 * Owner-chosen anti-leak settings of one project, applied in every member's browser.
 * No row = the defaults ({@link #DEFAULT_COPY_LINE_LIMIT} lines, watermark on).
 */
@Entity
@Table(
        name = "project_anti_leak_settings",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_anti_leak_settings_project",
                columnNames = "shared_project_id")
)
public class ProjectAntiLeakSettings {

    public static final int DEFAULT_COPY_LINE_LIMIT = 10;
    public static final boolean DEFAULT_WATERMARK_ENABLED = true;
    public static final int MIN_COPY_LINE_LIMIT = 0;
    public static final int MAX_COPY_LINE_LIMIT = 200;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long projectAntiLeakSettingsId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** Plain id (no JPA relation): the antileak module only needs the number. */
    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    /** Max lines a member may copy at once (0 = copying blocked). */
    @Column(nullable = false)
    private int copyLineLimit;

    @Column(nullable = false)
    private boolean watermarkEnabled;

    @Column(nullable = false)
    private Long updatedByUserAccountId;

    @Column(nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected ProjectAntiLeakSettings() {
    }

    public ProjectAntiLeakSettings(Long companyId, Long sharedProjectId, int copyLineLimit, boolean watermarkEnabled,
                                   Long updatedByUserAccountId) {
        this.companyId = companyId;
        this.sharedProjectId = sharedProjectId;
        this.copyLineLimit = copyLineLimit;
        this.watermarkEnabled = watermarkEnabled;
        this.updatedByUserAccountId = updatedByUserAccountId;
    }

    @PrePersist
    @PreUpdate
    void onSave() {
        this.updatedAt = Instant.now();
    }

    public void changeSettings(int copyLineLimit, boolean watermarkEnabled, Long updatedByUserAccountId) {
        this.copyLineLimit = copyLineLimit;
        this.watermarkEnabled = watermarkEnabled;
        this.updatedByUserAccountId = updatedByUserAccountId;
    }

    public Long getCompanyId() { return companyId; }
    public Long getProjectAntiLeakSettingsId() { return projectAntiLeakSettingsId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public int getCopyLineLimit() { return copyLineLimit; }
    public boolean isWatermarkEnabled() { return watermarkEnabled; }
    public Long getUpdatedByUserAccountId() { return updatedByUserAccountId; }
    public Instant getUpdatedAt() { return updatedAt; }
}
