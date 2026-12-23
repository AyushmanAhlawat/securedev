-- Feature O2: company accounts with a password and an authenticator app, sign-ups, server-side sessions, recovery
-- codes and password-reset links. Secrets are never stored in clear: passwords Argon2id, the TOTP secret encrypted
-- (AES-GCM), codes and tokens as keyed hashes. Login email codes and MFA tickets live in memory only (minutes).

-- Users: password, authenticator, lockout, company role (O3 replaces company_role with roles and permissions).
ALTER TABLE user_accounts ADD COLUMN password_hash VARCHAR(255);
ALTER TABLE user_accounts ADD COLUMN totp_secret_encrypted VARCHAR(255);
ALTER TABLE user_accounts ADD COLUMN totp_confirmed_at DATETIME(6);
ALTER TABLE user_accounts ADD COLUMN totp_last_used_step BIGINT;
ALTER TABLE user_accounts ADD COLUMN failed_login_count INT NOT NULL DEFAULT 0;
ALTER TABLE user_accounts ADD COLUMN locked_until DATETIME(6);
ALTER TABLE user_accounts ADD COLUMN company_role VARCHAR(20) NOT NULL DEFAULT 'MEMBER';
ALTER TABLE user_accounts ADD CONSTRAINT user_accounts_chk_2 CHECK (company_role IN ('OWNER', 'MEMBER'));
-- Whoever owns a project today owns the company it moved into.
UPDATE user_accounts SET company_role = 'OWNER'
WHERE user_account_id IN (SELECT owner_user_account_id FROM shared_projects);

-- A sign-up before its company exists (not tenant data yet): email check, then POST /companies creates the owner.
CREATE TABLE account_signups (
    signup_id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(120) NOT NULL,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    signup_status VARCHAR(30) NOT NULL,
    code_hash VARCHAR(64),
    code_expires_at DATETIME(6),
    code_attempts INT NOT NULL DEFAULT 0,
    code_sent_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    verified_at DATETIME(6),
    completed_at DATETIME(6),
    PRIMARY KEY (signup_id),
    CONSTRAINT account_signups_chk_1 CHECK (signup_status IN ('PENDING_VERIFICATION', 'VERIFIED', 'COMPLETED'))
);
CREATE INDEX idx_account_signup_created ON account_signups (created_at);

-- Ten one-time recovery codes per user (keyed hashes; shown once).
CREATE TABLE recovery_codes (
    recovery_code_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    user_account_id BIGINT NOT NULL,
    code_hash VARCHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    used_at DATETIME(6),
    PRIMARY KEY (recovery_code_id)
);
CREATE INDEX idx_recovery_code_company_user ON recovery_codes (company_id, user_account_id);
ALTER TABLE recovery_codes ADD CONSTRAINT fk_recovery_code_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE recovery_codes ADD CONSTRAINT fk_recovery_code_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;

-- One row per signed-in browser: revocation and the 7-day limit are checked on every request.
CREATE TABLE user_sessions (
    user_session_id VARCHAR(36) NOT NULL,
    company_id BIGINT NOT NULL,
    user_account_id BIGINT NOT NULL,
    sign_in_method VARCHAR(20) NOT NULL,
    user_agent VARCHAR(120),
    created_at DATETIME(6) NOT NULL,
    last_seen_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    revoked_at DATETIME(6),
    PRIMARY KEY (user_session_id),
    CONSTRAINT user_sessions_chk_1 CHECK (sign_in_method IN ('PASSWORD', 'GITHUB_LEGACY'))
);
CREATE INDEX idx_user_session_company_user ON user_sessions (company_id, user_account_id);
ALTER TABLE user_sessions ADD CONSTRAINT fk_user_session_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE user_sessions ADD CONSTRAINT fk_user_session_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;

-- Password-reset links: keyed hash of the token, 30 minutes, single use.
CREATE TABLE password_reset_tokens (
    password_reset_token_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    user_account_id BIGINT NOT NULL,
    token_hash VARCHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    used_at DATETIME(6),
    PRIMARY KEY (password_reset_token_id),
    CONSTRAINT uk_password_reset_token_hash UNIQUE (token_hash)
);
CREATE INDEX idx_password_reset_company_user ON password_reset_tokens (company_id, user_account_id);
ALTER TABLE password_reset_tokens ADD CONSTRAINT fk_password_reset_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE password_reset_tokens ADD CONSTRAINT fk_password_reset_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;
