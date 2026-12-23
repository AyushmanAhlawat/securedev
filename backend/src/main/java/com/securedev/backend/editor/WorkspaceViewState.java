package com.securedev.backend.editor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** A member's view of their workspace, as validated JSON of paths and positions (never file content). */
@Entity
@Table(name = "workspace_view_states")
public class WorkspaceViewState {

    static final int MAX_JSON_LENGTH = 16_000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "workspace_view_state_id")
    private Long workspaceViewStateId;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    @Column(name = "workspace_id", nullable = false, updatable = false, length = 40)
    private String workspaceId;

    @Column(name = "user_account_id", nullable = false, updatable = false)
    private Long userAccountId;

    @Column(name = "view_state_json", nullable = false, length = MAX_JSON_LENGTH)
    private String viewStateJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected WorkspaceViewState() {
    }

    public WorkspaceViewState(Long companyId, String workspaceId, Long userAccountId) {
        this.companyId = companyId;
        this.workspaceId = workspaceId;
        this.userAccountId = userAccountId;
    }

    public void replace(String json, Instant now) {
        this.viewStateJson = json;
        this.updatedAt = now;
    }

    public String getViewStateJson() { return viewStateJson; }
}
