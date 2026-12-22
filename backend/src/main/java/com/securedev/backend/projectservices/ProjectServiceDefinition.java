package com.securedev.backend.projectservices;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * A project's services definition: at most one PROPOSED (from the repo) and one CONFIRMED (by the owner) row
 * per project. The definition (with dev env values) is stored as JSON and never logged or audited.
 */
@Entity
@Table(
        name = "project_service_definitions",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_service_definition_state",
                columnNames = {"shared_project_id", "definition_state"})
)
public class ProjectServiceDefinition {

    private static final int MAX_DEFINITION_JSON_LENGTH = 200_000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_service_definition_id")
    private Long projectServiceDefinitionId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "definition_state", nullable = false, length = 20)
    private ProjectServicesState definitionState;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "definition_source", nullable = false, length = 20)
    private ProjectServicesSource definitionSource;

    /** CONFIRMED: 1, 2, … (every confirmation adds one). PROPOSED: 0. */
    @Column(name = "definition_version", nullable = false)
    private int definitionVersion;

    /** The validated definition as JSON; for a refused repo file: an empty definition (see problems). */
    @Column(name = "definition_json", nullable = false, length = MAX_DEFINITION_JSON_LENGTH)
    private String definitionJson;

    /** PROPOSED only: why the repo file was refused (fixed texts naming keys, never values), one per line. */
    @Column(name = "problems_text", length = 20_000)
    private String problemsText;

    @Column(name = "confirmed_by_user_account_id")
    private Long confirmedByUserAccountId;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected ProjectServiceDefinition() {
    }

    public ProjectServiceDefinition(Long companyId, Long sharedProjectId, ProjectServicesState definitionState) {
        this.companyId = companyId;
        this.sharedProjectId = sharedProjectId;
        this.definitionState = definitionState;
    }

    public void replaceProposal(ProjectServicesSource source, String newDefinitionJson, String newProblemsText,
                                Instant changedAt) {
        this.definitionSource = source;
        this.definitionVersion = 0;
        this.definitionJson = newDefinitionJson;
        this.problemsText = newProblemsText;
        this.updatedAt = changedAt;
    }

    public void confirm(ProjectServicesSource source, String newDefinitionJson, Long confirmingUserAccountId,
                        Instant confirmedTime) {
        this.definitionSource = source;
        this.definitionVersion++;
        this.definitionJson = newDefinitionJson;
        this.problemsText = null;
        this.confirmedByUserAccountId = confirmingUserAccountId;
        this.confirmedAt = confirmedTime;
        this.updatedAt = confirmedTime;
    }

    @PrePersist
    void onCreate() {
        if (updatedAt == null) {
            updatedAt = Instant.now();
        }
    }

    public Long getCompanyId() { return companyId; }
    public Long getProjectServiceDefinitionId() { return projectServiceDefinitionId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public ProjectServicesState getDefinitionState() { return definitionState; }
    public ProjectServicesSource getDefinitionSource() { return definitionSource; }
    public int getDefinitionVersion() { return definitionVersion; }
    public String getDefinitionJson() { return definitionJson; }
    public String getProblemsText() { return problemsText; }
    public Long getConfirmedByUserAccountId() { return confirmedByUserAccountId; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    @Override
    public String toString() {
        return "ProjectServiceDefinition[" + sharedProjectId + ", " + definitionState + ", v" + definitionVersion + "]";
    }
}
