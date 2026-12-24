# Feature M — Messages (24 Dec 2026, branch feature/messages-fonts-gateways)

## Rules (as built)
- **Levels.** CRITICAL: system alerts and the owner's company-wide incident broadcast only. IMPORTANT: permission
  `messages.important` (owner, admin; assignable to custom roles), only within the sender's scope (their projects,
  people who share a project with them, or the whole company with `messages.broadcast`). INFO: any member.
- **Audiences.** Whole company (`messages.broadcast`), a project's members (its channel; members only, others 404),
  specific people (1–20, same company; other ids 404).
- **Ranks.** OWNER > ADMIN > DEVELOPER > VIEWER; a custom role is ranked ADMIN, DEVELOPER (default) or VIEWER, chosen
  when created, never above the creator's own rank.
- **Anti-spam.** To a higher rank: INFO only, at most 3 a day per recipient until the recipient has written to the
  sender (then the daily limit ends; the INFO-only rule stays). Everyone: 30 messages an hour; broadcasts 5 a day.
  Counters in the shared store (Redis), atomic.
- **Mutes.** A project channel or a sender; CRITICAL and owner broadcasts always arrive. Muted recipients get no inbox
  row (the channel itself still shows every message).
- **Inbox.** The former alert rows (`user_alerts`): system alerts (no message) and one row per recipient per
  message; levels INFO / IMPORTANT (was WARNING) / CRITICAL. `/alerts` redirects to `/inbox`; the bell shows the inbox.
- **Retention.** Messages 1 year (`securedev.messages.retention`, their rows go with them), system alerts 90 days
  (`securedev.alerts.retention`).
- **Audit.** `MESSAGE_SENT` (level, audience, recipient and muted counts), `MESSAGE_MUTE_CHANGED`; never text.
- **Anti-leak.** Message text follows the project's copy limit and watermark (outside a project: the app defaults).
- **Pagination.** Keyset everywhere (inbox, sent, channel, conversation, alerts, updates, recent activity), at most
  50 per page; the UI shows the first 10 in a fixed-height panel with "Load more".

## Migration V13
Announcements → project messages (BREAKING → IMPORTANT, others INFO; author and time kept), then removed from the
notifications; WARNING alerts → IMPORTANT; custom roles → DEVELOPER rank; activity indexes by id. Tested on H2 and
MySQL 26.7.0 (`MessagesMigrationTest`); hot queries in `IndexReviewMysqlTest`.

## Open (J or later)
- Live updates (SSE/WebSocket) instead of the 60 s unread poll.
- Editing/deleting a sent message; message attachments.
- Per-recipient read receipts for senders.
- Browser check: inbox tabs with many projects on a narrow window, compose with a custom role (docs/manual-checks.md).
