-- Feature O3: roles, permissions and invites.
-- Built-in roles (OWNER, ADMIN, DEVELOPER, VIEWER) live in code; custom roles are rows here with their permissions.
-- Members who could work in projects before (company_role MEMBER) become DEVELOPER.

CREATE TABLE company_roles (
    company_role_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    role_name VARCHAR(60) NOT NULL,
    created_by_user_account_id BIGINT,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (company_role_id),
    CONSTRAINT uk_company_role_name UNIQUE (company_id, role_name)
);
ALTER TABLE company_roles ADD CONSTRAINT fk_company_role_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;

CREATE TABLE company_role_permissions (
    company_role_id BIGINT NOT NULL,
    permission_key VARCHAR(60) NOT NULL,
    PRIMARY KEY (company_role_id, permission_key)
);
ALTER TABLE company_role_permissions ADD CONSTRAINT fk_company_role_permission_role
    FOREIGN KEY (company_role_id) REFERENCES company_roles (company_role_id) ON DELETE CASCADE;

ALTER TABLE user_accounts DROP CONSTRAINT user_accounts_chk_2;
UPDATE user_accounts SET company_role = 'DEVELOPER' WHERE company_role = 'MEMBER';
ALTER TABLE user_accounts ALTER COLUMN company_role SET DEFAULT 'DEVELOPER';
ALTER TABLE user_accounts ADD CONSTRAINT user_accounts_chk_2
    CHECK (company_role IN ('OWNER', 'ADMIN', 'DEVELOPER', 'VIEWER', 'CUSTOM'));
ALTER TABLE user_accounts ADD COLUMN custom_role_id BIGINT;
ALTER TABLE user_accounts ADD CONSTRAINT fk_user_account_custom_role
    FOREIGN KEY (custom_role_id) REFERENCES company_roles (company_role_id) ON DELETE RESTRICT;

-- REMOVED: taken out of the company by an owner/admin; can no longer sign in (rows stay for the audit trail).
ALTER TABLE user_accounts DROP CONSTRAINT user_accounts_chk_1;
ALTER TABLE user_accounts ADD CONSTRAINT user_accounts_chk_1 CHECK (user_status IN ('INVITED', 'ACTIVE', 'REMOVED'));

CREATE TABLE invites (
    invite_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    email VARCHAR(254) NOT NULL,
    company_role VARCHAR(20) NOT NULL,
    custom_role_id BIGINT,
    existing_user_account_id BIGINT,
    token_hash VARCHAR(128) NOT NULL,
    invite_status VARCHAR(20) NOT NULL,
    invited_by_user_account_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    last_sent_at DATETIME(6) NOT NULL,
    send_count INT NOT NULL,
    accepted_at DATETIME(6),
    accepted_user_account_id BIGINT,
    revoked_at DATETIME(6),
    PRIMARY KEY (invite_id),
    CONSTRAINT uk_invite_token_hash UNIQUE (token_hash),
    CONSTRAINT invites_chk_1 CHECK (invite_status IN ('PENDING', 'ACCEPTED', 'REVOKED')),
    CONSTRAINT invites_chk_2 CHECK (company_role IN ('OWNER', 'ADMIN', 'DEVELOPER', 'VIEWER', 'CUSTOM'))
);
CREATE INDEX idx_invite_company_email ON invites (company_id, email);
ALTER TABLE invites ADD CONSTRAINT fk_invite_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
-- A deleted custom role leaves old (accepted/revoked) invites without it; pending ones block the delete (in code).
ALTER TABLE invites ADD CONSTRAINT fk_invite_custom_role
    FOREIGN KEY (custom_role_id) REFERENCES company_roles (company_role_id) ON DELETE SET NULL;
ALTER TABLE invites ADD CONSTRAINT fk_invite_existing_user
    FOREIGN KEY (existing_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE RESTRICT;

-- The projects an invite gives access to: the whole project (folder NULL) or one folder.
CREATE TABLE invite_project_access (
    invite_id BIGINT NOT NULL,
    shared_project_id BIGINT NOT NULL,
    shared_folder_path VARCHAR(500),
    PRIMARY KEY (invite_id, shared_project_id)
);
ALTER TABLE invite_project_access ADD CONSTRAINT fk_invite_access_invite
    FOREIGN KEY (invite_id) REFERENCES invites (invite_id) ON DELETE CASCADE;
ALTER TABLE invite_project_access ADD CONSTRAINT fk_invite_access_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;
