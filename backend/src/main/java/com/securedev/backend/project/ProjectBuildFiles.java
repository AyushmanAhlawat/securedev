package com.securedev.backend.project;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Root-level files the owner shares READ-ONLY with folder members (e.g. package.json, Cargo.toml), so they
 * can build their folder. Members get them on disk and may read them; saving or committing them is refused.
 */
@Entity
@Table(
        name = "project_build_files",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_project_build_files_project",
                columnNames = "shared_project_id")
)
public class ProjectBuildFiles {

    public static final int MAX_BUILD_FILES = 20;
    public static final int MAX_FILE_NAME_LENGTH = 100;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "project_build_files_id")
    private Long projectBuildFilesId;

    /** Feature O1: the owning company (tenant). */
    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "shared_project_id", nullable = false)
    private Long sharedProjectId;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "project_build_file_names", joinColumns = @JoinColumn(name = "project_build_files_id"))
    @OrderColumn(name = "position")
    @Column(name = "file_name", nullable = false, length = MAX_FILE_NAME_LENGTH)
    private List<String> fileNames = new ArrayList<>();

    @Column(name = "updated_by_user_account_id", nullable = false)
    private Long updatedByUserAccountId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** Required by JPA. */
    protected ProjectBuildFiles() {
    }

    public ProjectBuildFiles(Long companyId, Long sharedProjectId, Long updatedByUserAccountId) {
        this.companyId = companyId;
        this.sharedProjectId = sharedProjectId;
        this.updatedByUserAccountId = updatedByUserAccountId;
    }

    /** Only a safety net for a first save without a change time; updates set updatedAt explicitly. */
    @PrePersist
    void onCreate() {
        if (this.updatedAt == null) {
            this.updatedAt = Instant.now();
        }
    }

    /**
     * Sets the list and, if it differs, who changed it and when. Set explicitly: changing only the element
     * collection leaves the row itself clean, so @PreUpdate would never run (K-B2).
     *
     * @return true if the list changed
     */
    public boolean replaceFileNames(List<String> newFileNames, Long changedByUserAccountId, Instant changedAt) {
        if (this.updatedAt != null && this.fileNames.equals(newFileNames)) {
            return false;
        }
        this.fileNames.clear();
        this.fileNames.addAll(newFileNames);
        this.updatedByUserAccountId = changedByUserAccountId;
        this.updatedAt = changedAt;
        return true;
    }

    public Long getCompanyId() { return companyId; }
    public Long getSharedProjectId() { return sharedProjectId; }
    public List<String> getFileNames() { return List.copyOf(fileNames); }
    public Long getUpdatedByUserAccountId() { return updatedByUserAccountId; }
    public Instant getUpdatedAt() { return updatedAt; }
}
