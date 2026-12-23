-- Workspace polish: a member's editor settings (autosave on by default) and, per member and workspace, the view state
-- (open tab paths, active tab, cursor/scroll positions, panel layout). Paths and positions only — never file content.

CREATE TABLE user_editor_settings (
    user_account_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    autosave_enabled BOOLEAN NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_account_id)
);
ALTER TABLE user_editor_settings ADD CONSTRAINT fk_editor_settings_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE user_editor_settings ADD CONSTRAINT fk_editor_settings_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;

CREATE TABLE workspace_view_states (
    workspace_view_state_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    workspace_id VARCHAR(40) NOT NULL,
    user_account_id BIGINT NOT NULL,
    view_state_json VARCHAR(16000) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (workspace_view_state_id),
    CONSTRAINT uk_view_state_workspace_user UNIQUE (workspace_id, user_account_id)
);
CREATE INDEX idx_view_state_company ON workspace_view_states (company_id);
ALTER TABLE workspace_view_states ADD CONSTRAINT fk_view_state_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_view_states ADD CONSTRAINT fk_view_state_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id) ON DELETE CASCADE;
ALTER TABLE workspace_view_states ADD CONSTRAINT fk_view_state_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;
