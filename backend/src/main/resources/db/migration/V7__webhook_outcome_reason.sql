-- G-O4: a webhook delivery's reason is kept for every outcome (processed, ignored or failed), not only failures.
ALTER TABLE github_webhook_deliveries RENAME COLUMN failure_reason TO outcome_reason;
