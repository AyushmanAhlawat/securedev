package com.securedev.backend.access;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.Convert;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

/** Feature O3: a company's own role: a name and permissions from the fixed list. */
@Entity
@Table(name = "company_roles")
public class CustomRole {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "company_role_id")
    private Long customRoleId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "role_name", nullable = false, length = 60)
    private String roleName;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "company_role_permissions", joinColumns = @JoinColumn(name = "company_role_id"))
    @Column(name = "permission_key", nullable = false, length = 60)
    @Convert(converter = PermissionConverter.class)
    private Set<Permission> permissions = new HashSet<>();

    /** Feature M: ranked like ADMIN, DEVELOPER or VIEWER (anti-spam rules); never OWNER. */
    @Enumerated(EnumType.STRING)
    @Column(name = "role_rank", nullable = false, length = 10)
    private RoleRank rank = RoleRank.DEVELOPER;

    @Column(name = "created_by_user_account_id")
    private Long createdByUserAccountId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected CustomRole() {
    }

    public CustomRole(Long companyId, String roleName, Set<Permission> permissions, Long createdByUserAccountId,
                      Instant now) {
        this.companyId = companyId;
        this.createdByUserAccountId = createdByUserAccountId;
        this.createdAt = now;
        change(roleName, permissions, now);
    }

    public void change(String roleName, Set<Permission> permissions, Instant now) {
        this.roleName = roleName;
        this.permissions.clear();
        this.permissions.addAll(permissions);
        this.updatedAt = now;
    }

    public RoleRank rank() {
        return rank;
    }

    /** Feature M: the rank; set when created or changed (callers check it is not above their own). */
    public void rank(RoleRank rank) {
        if (rank == RoleRank.OWNER) {
            throw new IllegalArgumentException("A custom role cannot have the owner's rank");
        }
        this.rank = rank;
    }

    public Set<Permission> permissions() {
        return permissions.isEmpty() ? EnumSet.noneOf(Permission.class) : EnumSet.copyOf(permissions);
    }

    public Long getCustomRoleId() { return customRoleId; }
    public Long getCompanyId() { return companyId; }
    public String getRoleName() { return roleName; }
}
