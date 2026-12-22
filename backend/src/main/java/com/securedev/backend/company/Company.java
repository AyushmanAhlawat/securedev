package com.securedev.backend.company;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Feature O: a tenant. Every tenant row carries its company_id; a company never sees another company's data.
 * Details other than name and slug are filled at sign-up (O2); the company migrated from before O has none yet.
 */
@Entity
@Table(name = "companies")
public class Company {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "company_id")
    private Long companyId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    /** Typed at sign-in; unique. */
    @Column(name = "slug", nullable = false, length = 40, unique = true)
    private String slug;

    @Column(name = "business_type", length = 40)
    private String businessType;

    /** ISO 3166-1 alpha-2. */
    @Column(name = "country", length = 2)
    private String country;

    @Column(name = "time_zone", length = 64)
    private String timeZone;

    @Column(name = "team_size", length = 20)
    private String teamSize;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "company_status", nullable = false, length = 20)
    private CompanyStatus companyStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Required by JPA. */
    protected Company() {
    }

    public Company(String name, String slug) {
        this.name = name;
        this.slug = slug;
        this.companyStatus = CompanyStatus.ACTIVE;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public boolean isActive() {
        return companyStatus == CompanyStatus.ACTIVE;
    }

    public Long getCompanyId() { return companyId; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getBusinessType() { return businessType; }
    public String getCountry() { return country; }
    public String getTimeZone() { return timeZone; }
    public String getTeamSize() { return teamSize; }
    public CompanyStatus getCompanyStatus() { return companyStatus; }
    public Instant getCreatedAt() { return createdAt; }
}
