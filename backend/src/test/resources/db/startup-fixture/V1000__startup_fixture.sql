-- StartupJobsTest only: the data of an installation from before Feature O, as V3 leaves it (company "dm-infotech",
-- INVITED users), with work left behind by a stopped server: a RUNNING container row, a RUNNING setup run and a
-- CREATING workspace. ${legacyWorkspaces} is the test's old workspace root (its folders are moved at start-up).

INSERT INTO companies (company_id, name, slug, company_status, created_at)
VALUES (1, 'DM Infotech', 'dm-infotech', 'ACTIVE', CURRENT_TIMESTAMP);

INSERT INTO user_accounts (user_account_id, company_id, created_at, last_login_at, github_login, github_user_id, user_status)
VALUES (1, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'startup-owner', 1, 'INVITED'),
       (2, 1, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'startup-member', 2, 'INVITED');

INSERT INTO shared_projects (shared_project_id, company_id, created_at, default_branch_name, github_repo_name,
                             github_repo_owner, owner_user_account_id, github_app_installation_id, shared_project_status,
                             preview_enabled)
VALUES (1, 1, CURRENT_TIMESTAMP, 'main', 'startup', 'acme', 1, 77, 'ACTIVE', 0);

INSERT INTO project_members (company_id, created_at, project_member_role, member_user_account_id, shared_project_id)
VALUES (1, CURRENT_TIMESTAMP, 'OWNER', 1, 1), (1, CURRENT_TIMESTAMP, 'MEMBER', 2, 1);

INSERT INTO workspaces (workspace_id, company_id, created_at, status, workspace_directory_path, shared_project_id,
                        workspace_user_account_id)
VALUES ('ws-startup1', 1, CURRENT_TIMESTAMP, 'READY', '${legacyWorkspaces}/ws-startup1', 1, 1),
       ('ws-startup2', 1, CURRENT_TIMESTAMP, 'CREATING', '${legacyWorkspaces}/ws-startup2', 1, 2);

INSERT INTO workspace_containers (workspace_id, company_id, container_id, created_at, last_activity_at, spec_fingerprint,
                                  state, shared_project_id)
VALUES ('ws-startup1', 1, 'container-before-restart', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'fp', 'RUNNING', 1);

INSERT INTO workspace_setup_runs (company_id, command_count, definition_version, log_truncated, run_state, setup_log,
                                  shared_project_id, started_at, workspace_id, attempt_number, run_reason)
VALUES (1, 1, 1, 0, 'RUNNING', 'npm install', 1, CURRENT_TIMESTAMP, 'ws-startup1', 1, 'CONFIRMATION');
