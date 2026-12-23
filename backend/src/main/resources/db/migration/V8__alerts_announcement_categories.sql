-- Home dashboard: personal alerts (each row has one recipient, created by the events that already exist; kept 90
-- days) and a category for project announcements (default-branch updates have none).

CREATE TABLE user_alerts (
    alert_id BIGINT NOT NULL AUTO_INCREMENT,
    company_id BIGINT NOT NULL,
    recipient_user_account_id BIGINT NOT NULL,
    alert_type VARCHAR(40) NOT NULL,
    severity VARCHAR(10) NOT NULL,
    title VARCHAR(200) NOT NULL,
    body VARCHAR(500),
    link_route VARCHAR(200),
    shared_project_id BIGINT,
    created_at DATETIME(6) NOT NULL,
    read_at DATETIME(6),
    PRIMARY KEY (alert_id),
    CONSTRAINT user_alerts_chk_1 CHECK (severity IN ('INFO', 'WARNING', 'CRITICAL'))
);
CREATE INDEX idx_user_alert_recipient ON user_alerts (company_id, recipient_user_account_id, alert_id);
CREATE INDEX idx_user_alert_created ON user_alerts (created_at);
ALTER TABLE user_alerts ADD CONSTRAINT fk_user_alert_company
    FOREIGN KEY (company_id) REFERENCES companies (company_id) ON DELETE RESTRICT;
ALTER TABLE user_alerts ADD CONSTRAINT fk_user_alert_recipient
    FOREIGN KEY (recipient_user_account_id) REFERENCES user_accounts (user_account_id) ON DELETE CASCADE;
ALTER TABLE user_alerts ADD CONSTRAINT fk_user_alert_project
    FOREIGN KEY (shared_project_id) REFERENCES shared_projects (shared_project_id) ON DELETE CASCADE;

ALTER TABLE project_notifications ADD COLUMN category VARCHAR(20);
ALTER TABLE project_notifications ADD CONSTRAINT project_notifications_chk_category
    CHECK (category IS NULL OR category IN ('BREAKING', 'RELEASE', 'NOTICE'));
UPDATE project_notifications SET category = 'NOTICE' WHERE notification_type = 'ANNOUNCEMENT';
