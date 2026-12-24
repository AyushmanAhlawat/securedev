-- T-G1: Maven jars through the package gateway are counted like npm and crates downloads.
ALTER TABLE workspace_package_requests DROP CONSTRAINT workspace_package_requests_chk_1;
ALTER TABLE workspace_package_requests ADD CONSTRAINT workspace_package_requests_chk_1
    CHECK (ecosystem IN ('NPM', 'CRATES', 'MAVEN'));

-- Feature T (pre-push test gate): a project's test definition (PROPOSED from the repo, CONFIRMED by someone with
-- project.settings.manage), its gate mode, and each workspace's test runs (commit, result, capped log).

CREATE TABLE project_test_definitions (
    project_test_definition_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    definition_state VARCHAR(20) NOT NULL,
    definition_source VARCHAR(20) NOT NULL,
    commands_json MEDIUMTEXT NOT NULL,
    working_folder VARCHAR(1010),
    timeout_seconds INT NOT NULL,
    definition_version INT NOT NULL,
    problems_text VARCHAR(4000),
    confirmed_by_user_account_id BIGINT,
    confirmed_at DATETIME(6),
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (project_test_definition_id),
    CONSTRAINT uk_project_test_definition_state UNIQUE (shared_project_id, definition_state),
    CONSTRAINT project_test_definitions_chk_state CHECK (definition_state IN ('PROPOSED', 'CONFIRMED')),
    CONSTRAINT project_test_definitions_chk_source CHECK (definition_source IN ('REPOSITORY', 'DETECTED', 'MANUAL'))
);
CREATE INDEX idx_project_test_definition_company ON project_test_definitions (company_id);
ALTER TABLE project_test_definitions ADD CONSTRAINT fk_project_test_definition_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_test_definitions ADD CONSTRAINT fk_project_test_definition_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;

CREATE TABLE project_test_settings (
    shared_project_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    gate_mode VARCHAR(10) NOT NULL,
    updated_by_user_account_id BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (shared_project_id),
    CONSTRAINT project_test_settings_chk_mode CHECK (gate_mode IN ('OFF', 'WARN', 'REQUIRED'))
);
CREATE INDEX idx_project_test_settings_company ON project_test_settings (company_id);
ALTER TABLE project_test_settings ADD CONSTRAINT fk_project_test_settings_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_test_settings ADD CONSTRAINT fk_project_test_settings_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;

CREATE TABLE workspace_test_runs (
    workspace_test_run_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    workspace_id VARCHAR(40) NOT NULL,
    shared_project_id BIGINT NOT NULL,
    user_account_id BIGINT NOT NULL,
    commit_sha VARCHAR(40) NOT NULL,
    clean_work_tree BOOLEAN NOT NULL,
    definition_version INT NOT NULL,
    run_state VARCHAR(20) NOT NULL,
    command_count INT NOT NULL,
    failed_command_number INT,
    exit_code INT,
    failure_reason VARCHAR(30),
    missing_tool VARCHAR(40),
    started_at DATETIME(6) NOT NULL,
    finished_at DATETIME(6),
    test_log MEDIUMTEXT,
    log_truncated BOOLEAN NOT NULL,
    PRIMARY KEY (workspace_test_run_id),
    CONSTRAINT workspace_test_runs_chk_state CHECK (run_state IN ('RUNNING', 'PASSED', 'FAILED', 'TIMED_OUT'))
);
CREATE INDEX idx_workspace_test_run_workspace ON workspace_test_runs (workspace_id, workspace_test_run_id);
CREATE INDEX idx_workspace_test_run_company ON workspace_test_runs (company_id);
ALTER TABLE workspace_test_runs ADD CONSTRAINT fk_workspace_test_run_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_test_runs ADD CONSTRAINT fk_workspace_test_run_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id) ON DELETE CASCADE;
