package com.securedev.backend.toolchain;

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

/** Per-project toolchain options set by the owner. No row = defaults (base image). */
@Entity
@Table(
        name = "project_toolchain_settings",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_toolchain_settings_project",
                columnNames = "shared_project_id")
)
public class ProjectToolchainSettings {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_toolchain_settings_id")
    private Long projectToolchainSettingsId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    /** Use the Tauri image (only takes effect when rust is confirmed too). */
    @Column(name = "tauri_image_enabled", nullable = false)
    private boolean tauriImageEnabled;

    @Column(name = "updated_by_user_account_id", nullable = false)
    private Long updatedByUserAccountId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected ProjectToolchainSettings() {
    }

    public ProjectToolchainSettings(Long companyId, Long sharedProjectId, boolean tauriImageEnabled, Long updatedByUserAccountId) {
        this.companyId = companyId;
        this.sharedProjectId = sharedProjectId;
        this.tauriImageEnabled = tauriImageEnabled;
        this.updatedByUserAccountId = updatedByUserAccountId;
    }

    @PrePersist
    @PreUpdate
    void onSave() {
        this.updatedAt = Instant.now();
    }

    public void changeTauriImageEnabled(boolean newTauriImageEnabled, Long changedByUserAccountId) {
        this.tauriImageEnabled = newTauriImageEnabled;
        this.updatedByUserAccountId = changedByUserAccountId;
    }

    public Long getCompanyId() { return companyId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public boolean isTauriImageEnabled() { return tauriImageEnabled; }
    public Long getUpdatedByUserAccountId() { return updatedByUserAccountId; }
    public Instant getUpdatedAt() { return updatedAt; }
}
