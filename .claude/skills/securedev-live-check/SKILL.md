---
name: securedev-live-check
description: "Run a live check against the running app with the owner and member sessions."
disable-model-invocation: true
---

# SecureDev live check

Base URL `http://localhost:8080` only. Sessions only from `backend/.api-test-session` (owner) and
`backend/.api-test-session-member` (member), passed with `-b "$(cat …)"`; never printed.

1. **Sessions first:** a cheap GET with each session (e.g. `/api/v1/me/notifications/unread-count`).
   Any 401 → STOP and ask Ayushman to refresh that session file.
2. **Run each check** and report it as a table:
   `# | Check | Account | Expected | Actual | Result` (PASS/FAIL), with status codes and fixed messages only.
3. **Always include negative checks:** another member, the owner on the member's workspace, and a stranger
   or wrong path → 404/403 as specified.
4. **Audit check:** read-only `SELECT` of the feature's audit rows; show counts, statuses and durations; confirm no
   row contains file content, command text, env values, user-file paths beyond the convention, cookies or tokens.
5. **Anything on GitHub or in a browser:** STOP, give the exact clicks/URL to open, and wait for the reply.
6. **Tickets / preview URLs:** never print them; give a one-line command that copies it with `pbcopy`.
7. Do not modify Java code during the live check; report bugs with request, status and response body.
