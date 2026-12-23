-- Feature O4 (install flow, built before O3 by decision): each GitHub App installation belongs to exactly one company
-- (its GitHub id is the primary key, so it can never be linked twice). Webhooks find their company through it.
-- Onboarding: a company is usable once it has an installation and a project; skipping "invite your team" is kept here.

CREATE TABLE github_installations (
    github_installation_id BIGINT NOT NULL,
    company_id BIGINT NOT NULL,
    account_login VARCHAR(100) NOT NULL,
    installation_status VARCHAR(20) NOT NULL,
    linked_by_user_account_id BIGINT,
    linked_at DATETIME(6) NOT NULL,
    PRIMARY KEY (github_installation_id),
    CONSTRAINT github_installations_chk_1 CHECK (installation_status IN ('ACTIVE', 'SUSPENDED', 'REMOVED'))
);
CREATE INDEX idx_github_installation_company ON github_installations (company_id);
ALTER TABLE github_installations ADD CONSTRAINT fk_github_installation_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;

-- Installations already in use (from before Feature O) belong to the company of their projects; their status
-- follows the projects (any ACTIVE → ACTIVE, else any APP_SUSPENDED → SUSPENDED, else REMOVED).
INSERT INTO github_installations (github_installation_id, company_id, account_login, installation_status, linked_at)
SELECT p.github_app_installation_id, MIN(p.company_id), MIN(p.github_repo_owner),
       CASE WHEN SUM(CASE WHEN p.shared_project_status = 'ACTIVE' THEN 1 ELSE 0 END) > 0 THEN 'ACTIVE'
            WHEN SUM(CASE WHEN p.shared_project_status = 'APP_SUSPENDED' THEN 1 ELSE 0 END) > 0 THEN 'SUSPENDED'
            ELSE 'REMOVED' END,
       MIN(p.created_at)
FROM shared_projects p
WHERE p.github_app_installation_id IS NOT NULL
GROUP BY p.github_app_installation_id;

ALTER TABLE companies ADD COLUMN team_invite_skipped_at DATETIME(6);
