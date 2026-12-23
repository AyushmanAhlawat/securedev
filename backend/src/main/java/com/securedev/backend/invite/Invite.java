package com.securedev.backend.invite;

import com.securedev.backend.user.CompanyRole;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Feature O3: an invitation to join a company with a role and project access. Only the keyed hash of its one-time
 * token is stored; a resend replaces the token (the old link stops working).
 */
@Entity
@Table(name = "invites")
public class Invite {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "invite_id")
    private Long inviteId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "email", nullable = false, length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "company_role", nullable = false, length = 20)
    private CompanyRole companyRole;

    @Column(name = "custom_role_id")
    private Long customRoleId;

    /** An INVITED (or removed) account this invite is for: it keeps its project access. */
    @Column(name = "existing_user_account_id")
    private Long existingUserAccountId;

    @Column(name = "token_hash", nullable = false, length = 128)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "invite_status", nullable = false, length = 20)
    private InviteStatus inviteStatus;

    @Column(name = "invited_by_user_account_id", nullable = false)
    private Long invitedByUserAccountId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "last_sent_at", nullable = false)
    private Instant lastSentAt;

    @Column(name = "send_count", nullable = false)
    private int sendCount;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "accepted_user_account_id")
    private Long acceptedUserAccountId;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "invite_project_access", joinColumns = @JoinColumn(name = "invite_id"))
    private List<InviteProjectAccess> projectAccess = new ArrayList<>();

    /** Required by JPA. */
    protected Invite() {
    }

    public Invite(Long companyId, String email, CompanyRole companyRole, Long customRoleId, Long existingUserAccountId,
                  List<InviteProjectAccess> projectAccess, Long invitedByUserAccountId, String tokenHash,
                  Instant now, Instant expiresAt) {
        this.companyId = companyId;
        this.email = email;
        this.companyRole = companyRole;
        this.customRoleId = customRoleId;
        this.existingUserAccountId = existingUserAccountId;
        this.projectAccess = new ArrayList<>(projectAccess);
        this.invitedByUserAccountId = invitedByUserAccountId;
        this.tokenHash = tokenHash;
        this.inviteStatus = InviteStatus.PENDING;
        this.createdAt = now;
        this.expiresAt = expiresAt;
        this.lastSentAt = now;
        this.sendCount = 1;
    }

    public boolean isUsableAt(Instant now) {
        return inviteStatus == InviteStatus.PENDING && now.isBefore(expiresAt);
    }

    public boolean isExpiredAt(Instant now) {
        return inviteStatus == InviteStatus.PENDING && !now.isBefore(expiresAt);
    }

    /** A new link (the old one stops working) and a new expiry. */
    public void resend(String newTokenHash, Instant now, Instant newExpiresAt) {
        this.tokenHash = newTokenHash;
        this.lastSentAt = now;
        this.expiresAt = newExpiresAt;
        this.sendCount++;
    }

    public void revoke(Instant now) {
        this.inviteStatus = InviteStatus.REVOKED;
        this.revokedAt = now;
    }

    public void accept(Long userAccountId, Instant now) {
        this.inviteStatus = InviteStatus.ACCEPTED;
        this.acceptedAt = now;
        this.acceptedUserAccountId = userAccountId;
    }

    public Long getInviteId() { return inviteId; }
    public Long getCompanyId() { return companyId; }
    public String getEmail() { return email; }
    public CompanyRole getCompanyRole() { return companyRole; }
    public Long getCustomRoleId() { return customRoleId; }
    public Long getExistingUserAccountId() { return existingUserAccountId; }
    public InviteStatus getInviteStatus() { return inviteStatus; }
    public Long getInvitedByUserAccountId() { return invitedByUserAccountId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getLastSentAt() { return lastSentAt; }
    public int getSendCount() { return sendCount; }
    public Instant getAcceptedAt() { return acceptedAt; }
    public List<InviteProjectAccess> getProjectAccess() { return List.copyOf(projectAccess); }
}
