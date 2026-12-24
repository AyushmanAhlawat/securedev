package com.securedev.backend.testgate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Feature T: a project's test definition, one PROPOSED row (from the repository, maybe with problems) and one
 * CONFIRMED row (version + 1 on every confirmation). The commands are stored as a JSON list.
 */
@Entity
@Table(
        name = "project_test_definitions",
        uniqueConstraints = @UniqueConstraint(name = "uk_project_test_definition_state",
                columnNames = {"shared_project_id", "definition_state"})
)
public class ProjectTestDefinition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_test_definition_id")
    private Long projectTestDefinitionId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "shared_project_id", nullable = false, updatable = false)
    private Long sharedProjectId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "definition_state", nullable = false, length = 20, updatable = false)
    private TestDefinitionState definitionState;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "definition_source", nullable = false, length = 20)
    private TestDefinitionSource definitionSource;

    /** MEDIUMTEXT: a VARCHAR this wide would not fit MySQL's row size (the reader keeps it to 10 × 1000 characters). */
    @Column(name = "commands_json", nullable = false, length = 1_048_576)
    private String commandsJson;

    @Column(name = "working_folder", length = 1010)
    private String workingFolder;

    @Column(name = "timeout_seconds", nullable = false)
    private int timeoutSeconds;

    /** CONFIRMED: 1, 2, … ; PROPOSED: 0. */
    @Column(name = "definition_version", nullable = false)
    private int definitionVersion;

    /** PROPOSED only: why the repository's test section was refused (key names and positions, never values). */
    @Column(name = "problems_text", length = 4000)
    private String problemsText;

    @Column(name = "confirmed_by_user_account_id")
    private Long confirmedByUserAccountId;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProjectTestDefinition() {
    }

    public ProjectTestDefinition(Long companyId, Long sharedProjectId, TestDefinitionState definitionState) {
        this.companyId = companyId;
        this.sharedProjectId = sharedProjectId;
        this.definitionState = definitionState;
    }

    public void confirm(String commandsJson, String workingFolder, int timeoutSeconds, Long confirmedByUserAccountId,
                        Instant now) {
        this.definitionSource = TestDefinitionSource.MANUAL;
        this.commandsJson = commandsJson;
        this.workingFolder = workingFolder;
        this.timeoutSeconds = timeoutSeconds;
        this.definitionVersion++;
        this.problemsText = null;
        this.confirmedByUserAccountId = confirmedByUserAccountId;
        this.confirmedAt = now;
        this.updatedAt = now;
    }

    public void replaceProposal(TestDefinitionSource source, String commandsJson, String workingFolder,
                                int timeoutSeconds, String problemsText, Instant now) {
        this.definitionSource = source;
        this.commandsJson = commandsJson;
        this.workingFolder = workingFolder;
        this.timeoutSeconds = timeoutSeconds;
        this.problemsText = problemsText;
        this.updatedAt = now;
    }

    public Long getCompanyId() { return companyId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public TestDefinitionState getDefinitionState() { return definitionState; }
    public TestDefinitionSource getDefinitionSource() { return definitionSource; }
    public String getCommandsJson() { return commandsJson; }
    public String getWorkingFolder() { return workingFolder; }
    public int getTimeoutSeconds() { return timeoutSeconds; }
    public int getDefinitionVersion() { return definitionVersion; }
    public String getProblemsText() { return problemsText; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
