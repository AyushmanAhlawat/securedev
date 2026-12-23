-- Workspace polish Step 3: bulk-read detection per project (on/off and its threshold; NULL = the server's default).
ALTER TABLE project_anti_leak_settings ADD COLUMN bulk_read_detection_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE project_anti_leak_settings ADD COLUMN bulk_read_threshold INT;
ALTER TABLE project_anti_leak_settings ADD CONSTRAINT project_anti_leak_settings_chk_threshold
    CHECK (bulk_read_threshold IS NULL OR (bulk_read_threshold BETWEEN 10 AND 10000));
