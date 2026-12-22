-- Feature O1: what Hibernate added after the live baseline (C2 Part 2), and the two enum columns Hibernate created as
-- MySQL ENUM become VARCHAR like every other status column.

CREATE TABLE workspace_service_failures (
    workspace_service_failure_id BIGINT NOT NULL AUTO_INCREMENT,
    workspace_id VARCHAR(40) NOT NULL,
    service_alias VARCHAR(40) NOT NULL,
    reason VARCHAR(300) NOT NULL,
    recorded_at DATETIME(6) NOT NULL,
    PRIMARY KEY (workspace_service_failure_id),
    CONSTRAINT uk_workspace_service_failure UNIQUE (workspace_id, service_alias)
);

ALTER TABLE workspace_setup_runs ADD COLUMN attempt_number INT NOT NULL DEFAULT 1;
ALTER TABLE workspace_setup_runs ADD COLUMN run_reason VARCHAR(20) NOT NULL DEFAULT 'CONFIRMATION';
ALTER TABLE workspace_setup_runs ADD CONSTRAINT workspace_setup_runs_chk_2
    CHECK (run_reason IN ('CONFIRMATION', 'USER_REQUEST'));

ALTER TABLE project_members MODIFY project_member_role VARCHAR(20) NOT NULL;
ALTER TABLE project_members ADD CONSTRAINT project_members_chk_1 CHECK (project_member_role IN ('MEMBER', 'OWNER'));
ALTER TABLE workspaces MODIFY status VARCHAR(20) NOT NULL;
ALTER TABLE workspaces ADD CONSTRAINT workspaces_chk_1
    CHECK (status IN ('CREATING', 'READY', 'FAILED', 'DELETING', 'DELETED'));
