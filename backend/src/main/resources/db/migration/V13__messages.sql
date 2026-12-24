-- Feature M: messages. The per-recipient alert rows become the inbox (system alerts and messages in one place),
-- project announcements become project messages, custom roles get a rank for the anti-spam rules.

-- Ranks: OWNER > ADMIN > DEVELOPER > VIEWER; a custom role is ranked like one of the three below the owner.
ALTER TABLE company_roles ADD COLUMN role_rank VARCHAR(10) DEFAULT 'DEVELOPER' NOT NULL;
ALTER TABLE company_roles ADD CONSTRAINT company_roles_rank_chk CHECK (role_rank IN ('ADMIN', 'DEVELOPER', 'VIEWER'));

-- One row per message (its content lives only here); who received it: user_alerts rows with message_id.
CREATE TABLE messages (
    message_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    sender_user_account_id BIGINT,
    message_level VARCHAR(10) NOT NULL,
    audience_kind VARCHAR(10) NOT NULL,
    shared_project_id BIGINT,
    direct_key VARCHAR(41),
    subject VARCHAR(160) NOT NULL,
    body VARCHAR(4000),
    reply_to_message_id BIGINT,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (message_id),
    CONSTRAINT messages_level_chk CHECK (message_level IN ('CRITICAL', 'IMPORTANT', 'INFO')),
    CONSTRAINT messages_audience_chk CHECK (audience_kind IN ('COMPANY', 'PROJECT', 'USERS'))
);
CREATE INDEX idx_message_project ON messages (company_id, shared_project_id, message_id);
CREATE INDEX idx_message_sender ON messages (company_id, sender_user_account_id, message_id);
CREATE INDEX idx_message_direct ON messages (company_id, direct_key, message_id);
CREATE INDEX idx_message_created ON messages (created_at);
ALTER TABLE messages ADD CONSTRAINT fk_message_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE messages ADD CONSTRAINT fk_message_sender
    FOREIGN KEY (sender_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE SET NULL;
ALTER TABLE messages ADD CONSTRAINT fk_message_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;

-- The inbox: alert rows gain the message they deliver (NULL = a system alert); WARNING becomes IMPORTANT.
ALTER TABLE user_alerts ADD COLUMN message_id BIGINT;
ALTER TABLE user_alerts ADD CONSTRAINT fk_user_alert_message
    FOREIGN KEY (message_id) REFERENCES messages (message_id) ON DELETE CASCADE;
ALTER TABLE user_alerts DROP CONSTRAINT user_alerts_chk_1;
UPDATE user_alerts SET severity = 'IMPORTANT' WHERE severity = 'WARNING';
ALTER TABLE user_alerts ADD CONSTRAINT user_alerts_chk_1 CHECK (severity IN ('INFO', 'IMPORTANT', 'CRITICAL'));
CREATE INDEX idx_user_alert_tab ON user_alerts (company_id, recipient_user_account_id, severity, alert_id);
CREATE INDEX idx_user_alert_unread ON user_alerts (company_id, recipient_user_account_id, read_at, severity);

-- Mutes: a project channel or a sender (CRITICAL and owner broadcasts are delivered anyway).
CREATE TABLE message_mutes (
    message_mute_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    user_account_id BIGINT NOT NULL,
    mute_kind VARCHAR(10) NOT NULL,
    target_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (message_mute_id),
    CONSTRAINT uk_message_mute UNIQUE (company_id, user_account_id, mute_kind, target_id),
    CONSTRAINT message_mutes_kind_chk CHECK (mute_kind IN ('PROJECT', 'SENDER'))
);
ALTER TABLE message_mutes ADD CONSTRAINT fk_message_mute_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE message_mutes ADD CONSTRAINT fk_message_mute_user
    FOREIGN KEY (user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;

-- Project announcements become project-channel messages (BREAKING → IMPORTANT, the rest INFO), then go.
INSERT INTO messages (company_id, sender_user_account_id, message_level, audience_kind, shared_project_id, subject,
                      body, created_at)
SELECT company_id, created_by_user_account_id, CASE WHEN category = 'BREAKING' THEN 'IMPORTANT' ELSE 'INFO' END,
       'PROJECT', shared_project_id, title, body, created_at
FROM project_notifications WHERE notification_type = 'ANNOUNCEMENT' ORDER BY project_notification_id;
DELETE FROM project_notifications WHERE notification_type = 'ANNOUNCEMENT';

-- Recent activity is now a keyset page by audit_event_id (stable, no ties): indexes in that order. The V12
-- (company, actor, occurred_at) index served the old time-ordered Home query only.
CREATE INDEX idx_audit_company_actor_id ON audit_events (company_id, actor_user_account_id, audit_event_id);
CREATE INDEX idx_audit_company_project_id ON audit_events (company_id, shared_project_id, audit_event_id);
DROP INDEX idx_audit_company_actor_time ON audit_events;
