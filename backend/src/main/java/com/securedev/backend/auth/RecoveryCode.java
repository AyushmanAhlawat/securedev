package com.securedev.backend.auth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Feature O2: one of a user's ten one-time recovery codes (keyed hash only). */
@Entity
@Table(name = "recovery_codes")
public class RecoveryCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "recovery_code_id")
    private Long recoveryCodeId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "user_account_id", nullable = false, updatable = false)
    private Long userAccountId;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "used_at")
    private Instant usedAt;

    /** Required by JPA. */
    protected RecoveryCode() {
    }

    RecoveryCode(Long companyId, Long userAccountId, String codeHash, Instant now) {
        this.companyId = companyId;
        this.userAccountId = userAccountId;
        this.codeHash = codeHash;
        this.createdAt = now;
    }

    void markUsed(Instant now) {
        this.usedAt = now;
    }

    public Long getCompanyId() { return companyId; }
    public String getCodeHash() { return codeHash; }
    public Instant getUsedAt() { return usedAt; }
}
