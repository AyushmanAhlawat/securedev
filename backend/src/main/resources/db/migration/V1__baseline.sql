-- Feature O1: baseline = the live secureDev schema before Flyway (from SHOW CREATE TABLE, 2026-12-22).
-- An existing database is baselined at version 1 (this script is skipped there); a new one runs it.
-- Portable SQL: runs on MySQL and on H2 (MODE=MySQL) in tests.

CREATE TABLE user_accounts (
    user_account_id BIGINT NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6) NOT NULL,
    display_name VARCHAR(200),
    github_login VARCHAR(100) NOT NULL,
    github_user_id BIGINT NOT NULL,
    last_login_at DATETIME(6) NOT NULL,
    PRIMARY KEY (user_account_id),
    CONSTRAINT UK3rj0aii4wlmmur1hfk02wsgpa UNIQUE (github_user_id)
);

CREATE TABLE shared_projects (
    shared_project_id BIGINT NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6) NOT NULL,
    default_branch_name VARCHAR(255) NOT NULL,
    github_repo_name VARCHAR(100) NOT NULL,
    github_repo_owner VARCHAR(100) NOT NULL,
    owner_user_account_id BIGINT NOT NULL,
    github_app_installation_id BIGINT,
    shared_project_status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    preview_enabled BIT(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (shared_project_id),
    CONSTRAINT uk_shared_project_repo UNIQUE (github_repo_owner, github_repo_name),
    CONSTRAINT shared_projects_chk_1 CHECK (shared_project_status IN ('ACTIVE', 'APP_SUSPENDED', 'APP_ACCESS_REMOVED'))
);
ALTER TABLE shared_projects ADD CONSTRAINT FK9yh85g0yog1rbfdhgy2u4bfro
    FOREIGN KEY (owner_user_account_id) REFERENCES user_accounts (user_account_id);

CREATE TABLE project_members (
    project_member_id BIGINT NOT NULL AUTO_INCREMENT,
    created_at DATETIME(6) NOT NULL,
    project_member_role ENUM('MEMBER', 'OWNER') NOT NULL,
    shared_folder_path VARCHAR(500),
    invited_by_user_account_id BIGINT,
    member_user_account_id BIGINT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    PRIMARY KEY (project_member_id),
    CONSTRAINT uk_project_member_user UNIQUE (shared_project_id, member_user_account_id)
);
ALTER TABLE project_members ADD CONSTRAINT FKfnptpprlu0n09h8dtc35v855p
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id);
ALTER TABLE project_members ADD CONSTRAINT FKopokehykurpvecrxhap5d8sft
    FOREIGN KEY (member_user_account_id) REFERENCES user_accounts (user_account_id);
ALTER TABLE project_members ADD CONSTRAINT FKrw292ib0ghiq5iv34c5v75aa1
    FOREIGN KEY (invited_by_user_account_id) REFERENCES user_accounts (user_account_id);

CREATE TABLE workspaces (
    workspace_id VARCHAR(40) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    status ENUM('CREATING', 'DELETED', 'DELETING', 'FAILED', 'READY') NOT NULL,
    workspace_directory_path VARCHAR(1000) NOT NULL,
    shared_project_id BIGINT NOT NULL,
    workspace_user_account_id BIGINT NOT NULL,
    PRIMARY KEY (workspace_id),
    CONSTRAINT uk_workspace_project_user UNIQUE (shared_project_id, workspace_user_account_id)
);
ALTER TABLE workspaces ADD CONSTRAINT FKl2fggrxkc6wity4okdcfxos2x
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id);
ALTER TABLE workspaces ADD CONSTRAINT FKl6eqq6p5lk95w50iocii39kww
    FOREIGN KEY (workspace_user_account_id) REFERENCES user_accounts (user_account_id);

CREATE TABLE audit_events (
    audit_event_id BIGINT NOT NULL AUTO_INCREMENT,
    actor_user_account_id BIGINT,
    audit_event_type VARCHAR(40) NOT NULL,
    audit_target_description VARCHAR(500),
    occurred_at DATETIME(6) NOT NULL,
    shared_project_id BIGINT,
    PRIMARY KEY (audit_event_id)
);
CREATE INDEX idx_audit_project_time ON audit_events (shared_project_id, occurred_at);

CREATE TABLE github_webhook_deliveries (
    github_webhook_delivery_id BIGINT NOT NULL AUTO_INCREMENT,
    action VARCHAR(64),
    delivery_id VARCHAR(64) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    failure_reason VARCHAR(255),
    installation_id BIGINT,
    processed_at DATETIME(6),
    received_at DATETIME(6) NOT NULL,
    repository_full_name VARCHAR(201),
    status VARCHAR(20) NOT NULL,
    PRIMARY KEY (github_webhook_delivery_id),
    CONSTRAINT uk_github_webhook_delivery_id UNIQUE (delivery_id),
    CONSTRAINT github_webhook_deliveries_chk_1 CHECK (status IN ('RECEIVED', 'PROCESSED', 'IGNORED', 'FAILED'))
);

CREATE TABLE project_anti_leak_settings (
    project_anti_leak_settings_id BIGINT NOT NULL AUTO_INCREMENT,
    copy_line_limit INT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by_user_account_id BIGINT NOT NULL,
    watermark_enabled BIT(1) NOT NULL,
    PRIMARY KEY (project_anti_leak_settings_id),
    CONSTRAINT uk_project_anti_leak_settings_project UNIQUE (shared_project_id)
);

CREATE TABLE project_build_files (
    project_build_files_id BIGINT NOT NULL AUTO_INCREMENT,
    shared_project_id BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by_user_account_id BIGINT NOT NULL,
    PRIMARY KEY (project_build_files_id),
    CONSTRAINT uk_project_build_files_project UNIQUE (shared_project_id)
);

CREATE TABLE project_build_file_names (
    project_build_files_id BIGINT NOT NULL,
    file_name VARCHAR(100) NOT NULL,
    position INT NOT NULL,
    PRIMARY KEY (project_build_files_id, position),
    CONSTRAINT project_build_file_names_chk_1 CHECK (position >= 0)
);
ALTER TABLE project_build_file_names ADD CONSTRAINT FKqlqen2weoi21uktdck1rk0fg1
    FOREIGN KEY (project_build_files_id) REFERENCES project_build_files (project_build_files_id);

CREATE TABLE project_notifications (
    project_notification_id BIGINT NOT NULL AUTO_INCREMENT,
    body VARCHAR(2000),
    commit_count INT,
    created_at DATETIME(6) NOT NULL,
    created_by_user_account_id BIGINT,
    new_commit_id VARCHAR(40),
    notification_type VARCHAR(20) NOT NULL,
    shared_project_id BIGINT NOT NULL,
    title VARCHAR(120) NOT NULL,
    total_changed_files INT,
    PRIMARY KEY (project_notification_id),
    CONSTRAINT uk_project_notification_project_type_commit UNIQUE (shared_project_id, notification_type, new_commit_id),
    CONSTRAINT project_notifications_chk_1 CHECK (notification_type IN ('MAIN_UPDATED', 'ANNOUNCEMENT'))
);
CREATE INDEX idx_project_notification_created_at ON project_notifications (created_at);
CREATE INDEX idx_project_notification_project_id ON project_notifications (shared_project_id, project_notification_id);

CREATE TABLE project_notification_changed_paths (
    project_notification_changed_path_id BIGINT NOT NULL AUTO_INCREMENT,
    changed_path VARCHAR(1000) NOT NULL,
    project_notification_id BIGINT NOT NULL,
    PRIMARY KEY (project_notification_changed_path_id)
);
CREATE INDEX idx_notification_changed_path_notification ON project_notification_changed_paths (project_notification_id);

CREATE TABLE project_service_definitions (
    project_service_definition_id BIGINT NOT NULL AUTO_INCREMENT,
    confirmed_at DATETIME(6),
    confirmed_by_user_account_id BIGINT,
    definition_json MEDIUMTEXT NOT NULL,
    definition_source VARCHAR(20) NOT NULL,
    definition_state VARCHAR(20) NOT NULL,
    definition_version INT NOT NULL,
    problems_text TEXT,
    shared_project_id BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (project_service_definition_id),
    CONSTRAINT uk_project_service_definition_state UNIQUE (shared_project_id, definition_state),
    CONSTRAINT project_service_definitions_chk_1 CHECK (definition_source IN ('REPOSITORY', 'OWNER')),
    CONSTRAINT project_service_definitions_chk_2 CHECK (definition_state IN ('PROPOSED', 'CONFIRMED'))
);

CREATE TABLE project_toolchain_settings (
    project_toolchain_settings_id BIGINT NOT NULL AUTO_INCREMENT,
    shared_project_id BIGINT NOT NULL,
    tauri_image_enabled BIT(1) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    updated_by_user_account_id BIGINT NOT NULL,
    PRIMARY KEY (project_toolchain_settings_id),
    CONSTRAINT uk_project_toolchain_settings_project UNIQUE (shared_project_id)
);

CREATE TABLE project_toolchains (
    project_toolchain_id BIGINT NOT NULL AUTO_INCREMENT,
    confirmed_at DATETIME(6),
    confirmed_by_user_account_id BIGINT,
    exact_version VARCHAR(32),
    recorded_at DATETIME(6) NOT NULL,
    requested_version VARCHAR(32) NOT NULL,
    shared_project_id BIGINT NOT NULL,
    state VARCHAR(20) NOT NULL,
    tool_name VARCHAR(16) NOT NULL,
    PRIMARY KEY (project_toolchain_id),
    CONSTRAINT uk_project_toolchain_project_tool_state UNIQUE (shared_project_id, tool_name, state),
    CONSTRAINT project_toolchains_chk_1 CHECK (state IN ('PROPOSED', 'CONFIRMED'))
);

CREATE TABLE toolchain_installs (
    toolchain_install_id BIGINT NOT NULL AUTO_INCREMENT,
    architecture VARCHAR(16) NOT NULL,
    bin_relative_path VARCHAR(16),
    created_at DATETIME(6) NOT NULL,
    failure_reason VARCHAR(255),
    installed_at DATETIME(6),
    last_used_at DATETIME(6),
    manifest_sha256 VARCHAR(64),
    size_bytes BIGINT,
    state VARCHAR(20) NOT NULL,
    tool_name VARCHAR(16) NOT NULL,
    tool_version VARCHAR(32) NOT NULL,
    PRIMARY KEY (toolchain_install_id),
    CONSTRAINT uk_toolchain_install_tool_version_arch UNIQUE (tool_name, tool_version, architecture),
    CONSTRAINT toolchain_installs_chk_1 CHECK (state IN ('QUEUED', 'INSTALLING', 'READY', 'FAILED'))
);

CREATE TABLE user_notification_read_markers (
    user_notification_read_marker_id BIGINT NOT NULL AUTO_INCREMENT,
    last_read_notification_id BIGINT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    user_account_id BIGINT NOT NULL,
    PRIMARY KEY (user_notification_read_marker_id),
    CONSTRAINT uk_user_notification_read_marker_user_project UNIQUE (user_account_id, shared_project_id)
);

CREATE TABLE workspace_branches (
    workspace_branch_id BIGINT NOT NULL AUTO_INCREMENT,
    base_branch_name VARCHAR(255) NOT NULL,
    branch_name VARCHAR(255) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    owner_user_account_id BIGINT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    workspace_id VARCHAR(40) NOT NULL,
    PRIMARY KEY (workspace_branch_id),
    CONSTRAINT uk_workspace_branch_project_name UNIQUE (shared_project_id, branch_name)
);

CREATE TABLE workspace_containers (
    workspace_id VARCHAR(40) NOT NULL,
    container_id VARCHAR(80),
    created_at DATETIME(6) NOT NULL,
    last_activity_at DATETIME(6) NOT NULL,
    spec_fingerprint VARCHAR(64),
    state VARCHAR(20) NOT NULL,
    shared_project_id BIGINT,
    PRIMARY KEY (workspace_id),
    CONSTRAINT workspace_containers_chk_1 CHECK (state IN ('RUNNING', 'STOPPED', 'FAILED'))
);

CREATE TABLE workspace_package_requests (
    workspace_package_request_id BIGINT NOT NULL AUTO_INCREMENT,
    ecosystem VARCHAR(20) NOT NULL,
    first_seen_at DATETIME(6) NOT NULL,
    last_seen_at DATETIME(6) NOT NULL,
    package_name VARCHAR(214) NOT NULL,
    package_version VARCHAR(64) NOT NULL,
    request_count BIGINT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    user_account_id BIGINT NOT NULL,
    workspace_id VARCHAR(40) NOT NULL,
    PRIMARY KEY (workspace_package_request_id),
    CONSTRAINT uk_workspace_package_request UNIQUE (workspace_id, ecosystem, package_name, package_version),
    CONSTRAINT workspace_package_requests_chk_1 CHECK (ecosystem IN ('NPM', 'CRATES'))
);
CREATE INDEX idx_workspace_package_request_project ON workspace_package_requests (shared_project_id, last_seen_at);
CREATE INDEX idx_workspace_package_request_last_seen ON workspace_package_requests (last_seen_at);

CREATE TABLE workspace_setup_runs (
    workspace_setup_run_id BIGINT NOT NULL AUTO_INCREMENT,
    command_count INT NOT NULL,
    definition_version INT NOT NULL,
    exit_code INT,
    failed_command_number INT,
    finished_at DATETIME(6),
    log_truncated BIT(1) NOT NULL,
    run_state VARCHAR(20) NOT NULL,
    setup_log MEDIUMTEXT,
    shared_project_id BIGINT NOT NULL,
    started_at DATETIME(6) NOT NULL,
    workspace_id VARCHAR(40) NOT NULL,
    PRIMARY KEY (workspace_setup_run_id),
    CONSTRAINT uk_workspace_setup_run_workspace UNIQUE (workspace_id),
    CONSTRAINT workspace_setup_runs_chk_1 CHECK (run_state IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT'))
);
