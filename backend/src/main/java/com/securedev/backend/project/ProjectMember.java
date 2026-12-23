package com.securedev.backend.project;

import com.securedev.backend.user.UserAccount;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;

/**
 * Access of ONE user to ONE shared project.
 * sharedFolderPath == null  → whole project
 * sharedFolderPath == "src/payments" → only that folder (and its sub-folders)
 */
@Entity
@Table(
        name = "project_members",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_member_user",
                columnNames = {"shared_project_id", "member_user_account_id"})
)
public class ProjectMember {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long projectMemberId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "shared_project_id", nullable = false)
    private SharedProject sharedProject;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_user_account_id", nullable = false)
    private UserAccount memberUserAccount;

    /** Stored as text ("OWNER"/"MEMBER") so adding roles later never breaks old rows. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private ProjectMemberRole projectMemberRole;

    /** Workspace-relative folder, "/"-separated, no leading slash; null = whole project. */
    @Column(length = 500)
    private String sharedFolderPath;

    /** Who gave this access (for the audit trail). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invited_by_user_account_id")
    private UserAccount invitedByUserAccount;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected ProjectMember() {
    }

    public ProjectMember(SharedProject sharedProject, UserAccount memberUserAccount,
                         ProjectMemberRole projectMemberRole, String sharedFolderPath,
                         UserAccount invitedByUserAccount) {
        this.companyId = sharedProject.getCompanyId();
        this.sharedProject = sharedProject;
        this.memberUserAccount = memberUserAccount;
        this.projectMemberRole = projectMemberRole;
        this.sharedFolderPath = sharedFolderPath;
        this.invitedByUserAccount = invitedByUserAccount;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    /** Feature O3: whole project (null) or another folder; only while the member has no workspace here. */
    public void changeSharedFolder(String sharedFolderPath) {
        this.sharedFolderPath = sharedFolderPath;
    }

    public boolean isOwner() {
        return projectMemberRole == ProjectMemberRole.OWNER;
    }

    public boolean hasWholeProjectAccess() {
        return sharedFolderPath == null;
    }

    public Long getCompanyId() { return companyId; }
    public Long getProjectMemberId() { return projectMemberId; }
    public SharedProject getSharedProject() { return sharedProject; }
    public UserAccount getMemberUserAccount() { return memberUserAccount; }
    public ProjectMemberRole getProjectMemberRole() { return projectMemberRole; }
    public String getSharedFolderPath() { return sharedFolderPath; }
    public UserAccount getInvitedByUserAccount() { return invitedByUserAccount; }
    public Instant getCreatedAt() { return createdAt; }
}