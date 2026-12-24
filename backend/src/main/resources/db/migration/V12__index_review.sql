-- J5.5: indexes from the EXPLAIN review of the hot queries (IndexReviewMysqlTest, seeded tables).
-- Home "my recent actions": company + actor, newest first (was: the project index + a sort of every own row).
CREATE INDEX idx_audit_company_actor_time ON audit_events (company_id, actor_user_account_id, occurred_at);
-- Daily audit retention (J4.6): the oldest rows by time.
CREATE INDEX idx_audit_occurred_at ON audit_events (occurred_at);
-- A workspace's test runs, newest first, and the gate's latest run of a commit (was: two indexes merged + a sort).
CREATE INDEX idx_workspace_test_run_company_workspace ON workspace_test_runs (company_id, workspace_id, workspace_test_run_id);
