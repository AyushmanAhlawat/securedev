package com.securedev.backend.editor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** A member's editor settings (one row per member; none yet = the defaults: autosave on). */
@Entity
@Table(name = "user_editor_settings")
public class EditorSettings {

    @Id
    @Column(name = "user_account_id")
    private Long userAccountId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "autosave_enabled", nullable = false)
    private boolean autosaveEnabled;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected EditorSettings() {
    }

    public EditorSettings(Long companyId, Long userAccountId, boolean autosaveEnabled, Instant now) {
        this.companyId = companyId;
        this.userAccountId = userAccountId;
        this.autosaveEnabled = autosaveEnabled;
        this.updatedAt = now;
    }

    public void changeAutosave(boolean enabled, Instant now) {
        this.autosaveEnabled = enabled;
        this.updatedAt = now;
    }

    public Long getUserAccountId() { return userAccountId; }
    public Long getCompanyId() { return companyId; }
    public boolean isAutosaveEnabled() { return autosaveEnabled; }
}
