-- Feature O1: companies (tenants). Every tenant table gets company_id NOT NULL; today's data moves into "DM Infotech".
-- FK rules: CASCADE for children that exist only for their parent, RESTRICT where a parent must not vanish;
-- audit events, webhook deliveries, package requests and branch records keep history (no FK to what they describe);
-- a workspace's container row is removed by the container service after the workspace (see below).

CREATE TABLE companies (
    company_id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    slug VARCHAR(40) NOT NULL,
    business_type VARCHAR(40),
    country VARCHAR(2),
    time_zone VARCHAR(64),
    team_size VARCHAR(20),
    company_status VARCHAR(20) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (company_id),
    CONSTRAINT uk_company_slug UNIQUE (slug),
    CONSTRAINT companies_chk_1 CHECK (company_status IN ('ACTIVE', 'SUSPENDED'))
);

-- Only an existing installation has data to move; a new database starts without companies.
INSERT INTO companies (name, slug, company_status, created_at)
SELECT 'DM Infotech', 'dm-infotech', 'ACTIVE', MIN(created_at) FROM user_accounts HAVING COUNT(*) > 0;

-- ---------------------------------------------------------------------------------------------------------------
-- company_id on every tenant table (added nullable, filled, then NOT NULL)
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE user_accounts ADD COLUMN company_id BIGINT;
ALTER TABLE shared_projects ADD COLUMN company_id BIGINT;
ALTER TABLE project_members ADD COLUMN company_id BIGINT;
ALTER TABLE workspaces ADD COLUMN company_id BIGINT;
ALTER TABLE workspace_containers ADD COLUMN company_id BIGINT;
ALTER TABLE workspace_branches ADD COLUMN company_id BIGINT;
ALTER TABLE workspace_setup_runs ADD COLUMN company_id BIGINT;
ALTER TABLE workspace_service_failures ADD COLUMN company_id BIGINT;
ALTER TABLE workspace_package_requests ADD COLUMN company_id BIGINT;
ALTER TABLE project_service_definitions ADD COLUMN company_id BIGINT;
ALTER TABLE project_toolchains ADD COLUMN company_id BIGINT;
ALTER TABLE project_toolchain_settings ADD COLUMN company_id BIGINT;
ALTER TABLE project_anti_leak_settings ADD COLUMN company_id BIGINT;
ALTER TABLE project_build_files ADD COLUMN company_id BIGINT;
ALTER TABLE project_notifications ADD COLUMN company_id BIGINT;
ALTER TABLE project_notification_changed_paths ADD COLUMN company_id BIGINT;
ALTER TABLE user_notification_read_markers ADD COLUMN company_id BIGINT;
-- History tables: NULL = not tied to a company (e.g. a webhook from an unknown installation).
ALTER TABLE audit_events ADD COLUMN company_id BIGINT;
ALTER TABLE github_webhook_deliveries ADD COLUMN company_id BIGINT;

UPDATE user_accounts SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE shared_projects SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_members SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE workspaces SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE workspace_containers SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE workspace_branches SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE workspace_setup_runs SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE workspace_service_failures SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE workspace_package_requests SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_service_definitions SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_toolchains SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_toolchain_settings SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_anti_leak_settings SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_build_files SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_notifications SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE project_notification_changed_paths SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE user_notification_read_markers SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE audit_events SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');
UPDATE github_webhook_deliveries SET company_id = (SELECT company_id FROM companies WHERE slug = 'dm-infotech');

ALTER TABLE user_accounts MODIFY company_id BIGINT NOT NULL;
ALTER TABLE shared_projects MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_members MODIFY company_id BIGINT NOT NULL;
ALTER TABLE workspaces MODIFY company_id BIGINT NOT NULL;
ALTER TABLE workspace_containers MODIFY company_id BIGINT NOT NULL;
ALTER TABLE workspace_branches MODIFY company_id BIGINT NOT NULL;
ALTER TABLE workspace_setup_runs MODIFY company_id BIGINT NOT NULL;
ALTER TABLE workspace_service_failures MODIFY company_id BIGINT NOT NULL;
ALTER TABLE workspace_package_requests MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_service_definitions MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_toolchains MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_toolchain_settings MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_anti_leak_settings MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_build_files MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_notifications MODIFY company_id BIGINT NOT NULL;
ALTER TABLE project_notification_changed_paths MODIFY company_id BIGINT NOT NULL;
ALTER TABLE user_notification_read_markers MODIFY company_id BIGINT NOT NULL;

-- ---------------------------------------------------------------------------------------------------------------
-- Users: one company each; email (set at sign-up / invite) and GitHub identity unique per company.
-- Existing users signed in with GitHub: INVITED (they set a password through an invite link later).
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE user_accounts ADD COLUMN email VARCHAR(254);
ALTER TABLE user_accounts ADD COLUMN user_status VARCHAR(20) NOT NULL DEFAULT 'INVITED';
ALTER TABLE user_accounts ADD CONSTRAINT user_accounts_chk_1 CHECK (user_status IN ('INVITED', 'ACTIVE'));
ALTER TABLE user_accounts MODIFY github_user_id BIGINT;
ALTER TABLE user_accounts MODIFY github_login VARCHAR(100);
ALTER TABLE user_accounts DROP CONSTRAINT UK3rj0aii4wlmmur1hfk02wsgpa;
ALTER TABLE user_accounts ADD CONSTRAINT uk_user_company_email UNIQUE (company_id, email);
ALTER TABLE user_accounts ADD CONSTRAINT uk_user_company_github_user UNIQUE (company_id, github_user_id);

-- Projects: the same repository may be connected by two companies (each has its own project).
ALTER TABLE shared_projects DROP CONSTRAINT uk_shared_project_repo;
ALTER TABLE shared_projects ADD CONSTRAINT uk_shared_project_company_repo
    UNIQUE (company_id, github_repo_owner, github_repo_name);

-- Indexes that start with company_id where lists filter by it.
DROP INDEX idx_audit_project_time ON audit_events;
CREATE INDEX idx_audit_company_project_time ON audit_events (company_id, shared_project_id, occurred_at);
DROP INDEX idx_workspace_package_request_project ON workspace_package_requests;
CREATE INDEX idx_workspace_package_request_company_project
    ON workspace_package_requests (company_id, shared_project_id, last_seen_at);
DROP INDEX idx_project_notification_project_id ON project_notifications;
CREATE INDEX idx_project_notification_company_project
    ON project_notifications (company_id, shared_project_id, project_notification_id);
CREATE INDEX idx_webhook_delivery_company ON github_webhook_deliveries (company_id, received_at);

-- ---------------------------------------------------------------------------------------------------------------
-- Foreign keys. The old Hibernate-named ones are replaced by named ones with explicit delete rules.
-- ---------------------------------------------------------------------------------------------------------------
ALTER TABLE shared_projects DROP CONSTRAINT FK9yh85g0yog1rbfdhgy2u4bfro;
ALTER TABLE project_members DROP CONSTRAINT FKfnptpprlu0n09h8dtc35v855p;
ALTER TABLE project_members DROP CONSTRAINT FKopokehykurpvecrxhap5d8sft;
ALTER TABLE project_members DROP CONSTRAINT FKrw292ib0ghiq5iv34c5v75aa1;
ALTER TABLE workspaces DROP CONSTRAINT FKl2fggrxkc6wity4okdcfxos2x;
ALTER TABLE workspaces DROP CONSTRAINT FKl6eqq6p5lk95w50iocii39kww;
ALTER TABLE project_build_file_names DROP CONSTRAINT FKqlqen2weoi21uktdck1rk0fg1;

-- A company never vanishes while it has data (companies are suspended, not deleted).
ALTER TABLE user_accounts ADD CONSTRAINT fk_user_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE shared_projects ADD CONSTRAINT fk_project_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_members ADD CONSTRAINT fk_project_member_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspaces ADD CONSTRAINT fk_workspace_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_containers ADD CONSTRAINT fk_workspace_container_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_branches ADD CONSTRAINT fk_workspace_branch_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_setup_runs ADD CONSTRAINT fk_workspace_setup_run_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_service_failures ADD CONSTRAINT fk_workspace_service_failure_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE workspace_package_requests ADD CONSTRAINT fk_workspace_package_request_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_service_definitions ADD CONSTRAINT fk_project_service_definition_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_toolchains ADD CONSTRAINT fk_project_toolchain_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_toolchain_settings ADD CONSTRAINT fk_project_toolchain_settings_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_anti_leak_settings ADD CONSTRAINT fk_project_anti_leak_settings_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_build_files ADD CONSTRAINT fk_project_build_files_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_notifications ADD CONSTRAINT fk_project_notification_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE project_notification_changed_paths ADD CONSTRAINT fk_notification_changed_path_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE user_notification_read_markers ADD CONSTRAINT fk_read_marker_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;

-- People: a user who owns a project, is a member or has a workspace must not vanish.
ALTER TABLE shared_projects ADD CONSTRAINT fk_project_owner_user
    FOREIGN KEY (owner_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE RESTRICT;
ALTER TABLE project_members ADD CONSTRAINT fk_project_member_user
    FOREIGN KEY (member_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE RESTRICT;
ALTER TABLE project_members ADD CONSTRAINT fk_project_member_invited_by
    FOREIGN KEY (invited_by_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE RESTRICT;
ALTER TABLE workspaces ADD CONSTRAINT fk_workspace_user
    FOREIGN KEY (workspace_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE RESTRICT;
ALTER TABLE user_notification_read_markers ADD CONSTRAINT fk_read_marker_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;

-- A project's own settings and lists exist only for the project.
ALTER TABLE project_members ADD CONSTRAINT fk_project_member_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_anti_leak_settings ADD CONSTRAINT fk_project_anti_leak_settings_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_build_files ADD CONSTRAINT fk_project_build_files_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_build_file_names ADD CONSTRAINT fk_project_build_file_names_build_files
    FOREIGN KEY (project_build_files_id) REFERENCES project_build_files (project_build_files_id) ON DELETE CASCADE;
ALTER TABLE project_service_definitions ADD CONSTRAINT fk_project_service_definition_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_toolchain_settings ADD CONSTRAINT fk_project_toolchain_settings_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_toolchains ADD CONSTRAINT fk_project_toolchain_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_notifications ADD CONSTRAINT fk_project_notification_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
ALTER TABLE project_notification_changed_paths ADD CONSTRAINT fk_notification_changed_path_notification
    FOREIGN KEY (project_notification_id) REFERENCES project_notifications (project_notification_id) ON DELETE CASCADE;
ALTER TABLE user_notification_read_markers ADD CONSTRAINT fk_read_marker_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;

-- Workspaces hold folders and containers: removed through the workspace service, never by a project delete.
-- workspace_containers has no FK to workspaces: its row must outlive the workspace row until the after-commit
-- clean-up has removed (and audited) the container it names; the container service then deletes the row.
ALTER TABLE workspaces ADD CONSTRAINT fk_workspace_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE RESTRICT;
ALTER TABLE workspace_setup_runs ADD CONSTRAINT fk_workspace_setup_run_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id) ON DELETE CASCADE;
ALTER TABLE workspace_service_failures ADD CONSTRAINT fk_workspace_service_failure_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (workspace_id) ON DELETE CASCADE;
