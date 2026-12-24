package com.securedev.backend.message;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** Feature M: a member muted a project channel or a sender (never CRITICAL or owner broadcasts). */
@Entity
@Table(name = "message_mutes")
public class MessageMute {

    public enum Kind { PROJECT, SENDER }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "message_mute_id")
    private Long messageMuteId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "user_account_id", nullable = false, updatable = false)
    private Long userAccountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "mute_kind", nullable = false, length = 10, updatable = false)
    private Kind kind;

    @Column(name = "target_id", nullable = false, updatable = false)
    private Long targetId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected MessageMute() {
    }

    public MessageMute(Long companyId, Long userAccountId, Kind kind, Long targetId, Instant createdAt) {
        this.companyId = companyId;
        this.userAccountId = userAccountId;
        this.kind = kind;
        this.targetId = targetId;
        this.createdAt = createdAt;
    }

    public Kind getKind() { return kind; }
    public Long getTargetId() { return targetId; }
    public Long getUserAccountId() { return userAccountId; }
}
