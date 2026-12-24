package com.securedev.backend.testgate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** Feature T: a project's chosen gate mode (no row = REQUIRED once a test definition is confirmed). */
@Entity
@Table(name = "project_test_settings")
public class ProjectTestSettings {

    @Id
    @Column(name = "shared_project_id")
    private Long sharedProjectId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "gate_mode", nullable = false, length = 10)
    private TestGateMode gateMode;

    @Column(name = "updated_by_user_account_id", nullable = false)
    private Long updatedByUserAccountId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProjectTestSettings() {
    }

    public ProjectTestSettings(Long companyId, Long sharedProjectId) {
        this.companyId = companyId;
        this.sharedProjectId = sharedProjectId;
    }

    public void changeGateMode(TestGateMode gateMode, Long updatedByUserAccountId, Instant now) {
        this.gateMode = gateMode;
        this.updatedByUserAccountId = updatedByUserAccountId;
        this.updatedAt = now;
    }

    public TestGateMode getGateMode() { return gateMode; }
}
