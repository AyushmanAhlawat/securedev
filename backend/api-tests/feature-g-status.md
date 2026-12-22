# Feature G status pack: GitHub webhooks

Run on 2026-12-16 against `http://localhost:8080`. Owner session (AyushmanAhlawat, user 1).
Project 2 (AyushmanAhlawat/spendlens), App installation 193261609, workspace `ws-dcf9754e`.
GitHub delivered webhooks through ngrok to `POST /api/v1/github/webhooks`. I made no calls outside localhost.
The webhook secret, signatures, tokens, payloads and cookies were never printed or saved.

## 1. Summary

**Feature G: PASS. 13 of 13 checks passed, 1 skipped (#12, not possible by design).**
- No bugs found.
- 4 minor observations (section 3). None of them is a security issue. O1 and O3 were fixed after the run.
- Carry-over: B1 from Feature F was re-tested live and is fixed (#1).

## 2. Results

`W` = `/api/v1/workspaces/ws-dcf9754e`. "Signed" means GitHub sent it with the real secret. The test-made requests used no signature or a fake one.

| # | Check | Request (no secrets) | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | B1 re-test: duplicate PR | POST W/pull-requests (f-test → main, PR #2 open) | 409 | 409 | PASS |
| 2 | Status column on existing project | `SELECT … FROM shared_projects` | ACTIVE | project 2 ACTIVE (`varchar(30)`, default `ACTIVE`) | PASS |
| 3 | Earlier delivery | `SELECT … FROM github_webhook_deliveries` | stored, not acted on | row 1 `installation`/`new_permissions_accepted`, IGNORED "action not handled" | PASS |
| 4 | Missing / wrong signature | POST webhook path, no `X-Hub-Signature-256`; then a fake `sha256=` value | 401, 401; audited | 401, 401; audit 39–40 `GITHUB_WEBHOOK_REJECTED` ("missing signature", "invalid signature"), actor and project NULL | PASS |
| 5 | Bad delivery id + fake signature | POST with an invalid `X-GitHub-Delivery` and a fake signature | 401 (signature checked first) | 401; audit 41 "invalid signature", bad id not stored | PASS |
| 6 | Body over 1 MB | POST > 1,048,576 bytes, with `Content-Length` and chunked | 413 | 413 / 413 | PASS |
| 7 | Neighbouring paths | POST `/api/v1/github/webhooks/extra`, `/api/v1/github/webhooksX` | not 2xx | 403 / 403 | PASS |
| 8 | Mirror before push | `git rev-parse main` in `git-mirrors/2.git` | baseline | `c39f7c2…` ("chore: initial repo structure"), no FETCH_HEAD | PASS |
| 9 | [ME] Commit to main on GitHub | README edit on github.com | — | commit `73d71f42ad10…` "Add SecureDev G webhook test to README" | done |
| 10 | Push refreshes mirror | signed `push` (delivery `49dd6aa4-…`) | row PROCESSED; `REPOSITORY_MIRROR_REFRESHED`; mirror main = new commit | row 2 `push`, PROCESSED in 2.7 s; audit 42 `REPOSITORY_MIRROR_REFRESHED` (actor NULL, "AyushmanAhlawat/spendlens (delivery 49dd6aa4-…)"); mirror main `c39f7c2` → `73d71f4`; FETCH_HEAD written 18:27 IST | PASS |
| 11 | [ME] Redeliver same push | GitHub "Redeliver" of `49dd6aa4-…` | 200, no new row, no second refresh | still 2 rows; no second refresh event (GitHub showed 200, per Ayushman) | PASS |
| 12 | New workspace sees new commit | POST /api/v1/workspaces `{"sharedProjectId":2}` | new workspace, or skip | 200 with the **existing** `ws-dcf9754e`: there is one workspace per user per project, so a second one can't be opened. Existing workspace not deleted | SKIPPED |
| 13 | [ME] Remove spendlens from installation | GitHub App → Configure | — | done | done |
| 14 | Removal disables project | signed `installation_repositories`/`removed` | PROCESSED; `APP_ACCESS_REMOVED`; `PROJECT_DISABLED` | row 3 PROCESSED ("1 project(s) changed"); project 2 `APP_ACCESS_REMOVED`; audit 45 `PROJECT_DISABLED` (actor NULL) | PASS |
| 15 | Disabled project is blocked | GET W/files, W/files/content?path=README.md, W/changes; POST W/push; POST /api/v1/workspaces; GET /api/v1/projects/2; GET …/audit-events | 409 ×5; 200 ×2 | 409 ×5; 200 ×2 (details show `sharedProjectStatus: APP_ACCESS_REMOVED`). GET W returned 200 READY (observation O1) | PASS |
| 16 | [ME] Add spendlens back | GitHub App → Configure | — | done; `added` delivery IGNORED as designed (reconnect is manual) | done |
| 17 | Owner reconnects | POST /api/v1/projects `{"githubRepoOwner":"AyushmanAhlawat","githubRepoName":"spendlens"}` | 201, id 2, ACTIVE, `PROJECT_ENABLED`, file read works | 201, id 2, ACTIVE; audit 46 `PROJECT_ENABLED` "(owner reconnected, was APP_ACCESS_REMOVED)", 47 `PROJECT_CONNECTED`; W/files and README read 200 (audit 48 `FILE_OPENED`); a second POST returned 409 (already active) | PASS |

Checks counted: 1–8, 10, 11, 14, 15, 17 (13). Steps 9, 13 and 16 were Ayushman's GitHub actions. Step 12 was skipped.

All webhook deliveries stored:

| Row | Event / action | Repo | Status | Reason column |
|---|---|---|---|---|
| 1 | installation / new_permissions_accepted | — | IGNORED | action not handled |
| 2 | push | AyushmanAhlawat/spendlens | PROCESSED | — |
| 3 | installation_repositories / removed | AyushmanAhlawat/spendlens | PROCESSED | 1 project(s) changed |
| 4 | installation_repositories / added | — | IGNORED | action not handled |
| 5 | installation_repositories / removed | — | IGNORED | no project status changed |
| 6 | installation_repositories / added | — | IGNORED | action not handled |

GitHub sent rows 4–6 while repository access was being changed in steps 13 and 16. None of them named a SecureDev project, so nothing changed.

## 3. Bugs found

**None.** Observations (O1 and O3 fixed after the run; the others are open):

- **O1: GET W is not blocked for a disabled project. FIXED 2026-12-16.**
  - Fix: `WorkspaceServiceImpl.getWorkspace` now runs `requireProjectAccess`, like the other workspace routes. This also blocks a removed member from reading their old workspace's details.
  - Verified: unit test (`disabledProjectAnswers409UntilTheOwnerReconnects`: 409 while disabled, 200 after reconnect); 79/79 tests pass. Live after restart: GET W 200 (active), unknown workspace 404, no session 401. The live disabled case was not repeated.
  - Original report:
  - Request: `GET /api/v1/workspaces/ws-dcf9754e` while project 2 was `APP_ACCESS_REMOVED`.
  - Status: 200.
  - Body: `{"workspaceId":"ws-dcf9754e","sharedProjectId":2,"githubRepoFullName":"AyushmanAhlawat/spendlens","status":"READY"}`.
  - Likely cause: `getWorkspace` doesn't go through `ProjectAccessPolicy`, so it skips the ACTIVE check.
  - Impact: no file content leaks, because every file and git route returned 409. A UI would still show the workspace as READY.
- **O2 (fixed in K): open workspaces aren't refreshed by push webhooks.** Feature K added "update from main" (see `feature-k-status.md`).
  - Only the shared copy of the repo is fetched. `ws-dcf9754e` still has `main` at `c39f7c2`.
  - This is by design in G, but users won't see new commits on `main` until their workspace is re-prepared or synced.
- **O3: the 409 message isn't visible over HTTP. FIXED 2026-12-16 (Feature H, step H0).**
  - Fix: new `config/GlobalApiExceptionHandler` returns `{status, error, message, path}`; `message` is the safe `ResponseStatusException` reason. Validation errors name fields only (values never echoed); any other exception is a 500 "Unexpected server error" and logs the exception class only. `server.error.include-message`/`include-stacktrace` stay at their safe defaults.
  - Verified: `GlobalApiExceptionHandlerTest` (5 tests); full suite 84/84. Live (2026-12-16, Feature H checkpoint 1): 409 duplicate branch shows "A branch with this name already exists"; 404 unknown workspace shows "Workspace not found".
  - Original report:
  - Production error bodies hold only `status` and `error`, so the text "This project's GitHub access was removed by the owner" can't be checked live. Unit tests cover it.
  - Same known issue as Feature F.
- **O4: column naming.** `github_webhook_deliveries.failure_reason` also holds normal outcome notes ("1 project(s) changed", "action not handled"). Consider renaming it to `outcome_reason` when moving to Flyway.

## 4. Security confirmations

- **Signature first.**
  - Unsigned or wrongly signed requests get 401 before any header or body checks. A bad delivery id gets 401, not 400.
  - Rejections are audited with only a fixed reason and, when well-formed, the delivery id. No signature or body is ever stored.
- **Size limit.** Bodies over 1 MB return 413, whether sent with `Content-Length` or chunked.
- **Exact path.** Only `POST /api/v1/github/webhooks` is open (CSRF exempt, no session). Neighbouring paths return 403.
- **Rejected calls store nothing.** Tests 4–7 added no delivery rows.
- **Replay safe.** A redelivered push wrote no new row, ran no new refresh and wrote no new audit event.
- **Owner removal works.** Removing the repo from the App disabled the project within ~0.1 s of receipt.
  - Workspace file routes, push and opening a workspace all returned 409. Project details and the audit log stayed readable for members.
- **Re-adding alone is not enough.** The `added` webhook did nothing; only the owner's reconnect re-enabled the same project row (id 2). Reconnecting an active project returns 409.
- **No secrets stored.**
  - 0 audit rows and 0 delivery rows contain `sha256=`, `ghs_`, `ghp_`, `github_pat_`, `x-access-token`, `Authorization`, `JSESSIONID` or key text.
  - Mirror `git-mirrors/2.git/config` has a plain `https://github.com/AyushmanAhlawat/spendlens.git` URL with no extraheader or credentials. 0 files in the mirror contain token-like text.
- **Webhook actions have no user actor.** All webhook-driven audit events have actor NULL. Owner actions (`PROJECT_ENABLED`, `PROJECT_CONNECTED`) are attributed to user 1.

## 5. Cleanup (on GitHub, by Ayushman)

| What | Value | Action |
|---|---|---|
| Pull request | #2: https://github.com/AyushmanAhlawat/spendlens/pull/2 (f-test → main, open) | close without merging |
| Pull request | #1: https://github.com/AyushmanAhlawat/spendlens/pull/1 (closed) | none |
| Branch | `securedev/AyushmanAhlawat/f-test` (commit `d23689890210…`) | delete after closing PR #2 |
| Test commit on `main` | `73d71f42ad10…` "Add SecureDev G webhook test to README" (from step 9) | revert or edit out the README line if you want `main` clean |
| App installation | spendlens was removed and re-added in steps 13/16 | check that the repo list is what you want (rows 4–6 show other repos changed too) |

SecureDev side:
- **Keep** the `github_webhook_deliveries` rows (1–6), audit events 39–48, the `workspace_branches` row and `ws-dcf9754e`, unless you decide otherwise.
- **Test session:** the owner session in `backend/.api-test-session` was refreshed during this run (old one returned 401 at step 10).

## 6. Project status

| Area | Done | Tested | Status / notes |
|---|---|---|---|
| Base (Spring Boot, MySQL, sessions) | Done | Tested | |
| A–C (projects, sharing, files, audit) | Done | Tested | Known: removed route returns 403 instead of 404 for anonymous calls |
| D (OAuth identity, GitHub App) | Done | Tested | |
| E (async workspace prep, mirrors) | Done | Tested | |
| F (branch, commit, push, PR) + Git lockdown | Done | Tested | B1 fixed and verified live; member test pending |
| G (GitHub webhooks) | Done | Tested | 13/13 PASS; O1, O3 fixed; O2 fixed in K; O4 open |
| H | Pending | Pending | Not started |
| I | Pending | Pending | Not started |
| J | Pending | Pending | Logging review |
| UI | Pending | Pending | Needs the error-message decision |

### Open follow-ups
- **Member tests.** Save `backend/.api-test-session-member` (secureDevUser1). Re-run F #28 and check a member gets 409 on a disabled project.
- **O2 (fixed in K).** Open workspaces pick up new `main` commits through "update from main".
- **A/B Postman collection.** Not created yet.
- **CSRF.** Session-cookie POST/PUT routes need a decision before the UI ships. The webhook path is already exempt and protected by its signature check.
- **Flyway.** Schema is still created by Hibernate (`github_webhook_deliveries`, `shared_project_status`); move to versioned migrations. O4 rename fits here.
- **Logging review (J).**
  - Spring's `UserDetailsServiceAutoConfiguration` prints a generated password at startup; disable it.
  - Confirm no secrets reach production logs.
  - Rate-limit or cap `GITHUB_WEBHOOK_REJECTED` audit rows so unsigned spam can't flood the audit table.
