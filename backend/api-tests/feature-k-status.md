# Feature K — Update from main, notifications, announcements, safe saves

Status: **DONE**. All live checks PASS. Bugs K-B1 and K-B2 are fixed; no open bugs.
Tests: `mvn clean test`: **224 run, 0 failures, 0 errors, 1 skipped** (180 at the end of I). The leak scan of the test log was clean.

## 1. Summary

| Part | Content |
|---|---|
| B | The default branch is read from GitHub at connect/reconnect (the request value is ignored). Push webhooks adopt `repository.default_branch`, audited as `PROJECT_DEFAULT_BRANCH_CHANGED`. |
| K1 | A default-branch push publishes one `DefaultBranchUpdatedEvent` per delivery, after commit and only once the mirror contains the `after` commit. |
| K2 | Git layer: fetch from the local mirror, commits behind, incoming paths, merge / fast-forward. Conflicts are found **in memory first** (`git merge-tree --write-tree`); a real merge that still fails is aborted and verified, and the folder limits are re-applied after every merge. |
| K3 | `GET /api/v1/workspaces/{id}/sync-status`: counts only. |
| K4–K6 | `notification` module: MAIN_UPDATED, unique per (project, commit); feed `GET /api/v1/me/notifications`, `/unread-count`, `POST /read`; total and in-your-folder counts, never names. |
| K7 | `POST /api/v1/workspaces/{id}/update-from-default-branch`, under the same per-workspace lock as commit/push. |
| K8 | `POST/GET /api/v1/projects/{id}/announcements`, `DELETE …/announcements/{announcementId}` (owner only). The author's own items count as read for them. |
| K9 | File content responses include `version` (SHA-256) and an `ETag`. A PUT accepts `If-Match` or `expectedVersion`; a stale version gets 409 and the file is untouched; no header means the old behaviour. Saves take the workspace lock. |
| K10 | Audit types: `WORKSPACE_UPDATED_FROM_DEFAULT_BRANCH`, `WORKSPACE_UPDATE_CONFLICT`, `WORKSPACE_CHANGES_DISCARDED`, `ANNOUNCEMENT_POSTED`, `ANNOUNCEMENT_DELETED` (counts and ids only). |
| K11 | New tests: `WorkspaceUpdateFromDefaultBranchTest` (10), `ProjectAnnouncementApiTest` (4), `WorkspaceDefaultBranchMergeTest` (+1, in-memory conflict check), `NotificationFeedApiTest`, `WorkspaceSyncStatusTest`, `DefaultBranchUpdatedEventTest`, `DefaultBranchUpdateTrackerImplTest`, `ProjectDefaultBranchApiTest`. |
| K12 | `POST /api/v1/workspaces/{id}/changes/discard {paths}`: only the member's folder and read-only build files; under the lock; audited with the count only. An update never discards anything itself. |

## 2. Live check results

Project 2 (AyushmanAhlawat/spendlens). Member secureDevUser1 (folder `frontend`), workspace `ws-26c379ea`.

### Part 2 (K1–K6)

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Push to `main` (`8c99fda`) | GitHub | 1 MAIN_UPDATED | notification 1, 1 commit, 1 file | PASS |
| 2 | Redelivery | GitHub | no duplicate | no new row, still 1 | PASS |
| 3 | Push to `k-test-branch` | GitHub | no notification | none | PASS |
| 4 | Member feed / owner feed | both | counts, no names | in-folder 1, 0 names | PASS |
| 5 | Mark read | member | unread 0 | 0 (owner still 1) | PASS |
| 6 | Unknown field / no session | member / none | 400 / 401 | 400 / 401 | PASS |

### Part 3 (K7–K12)

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Create own branch `k-live` | member | 201 | 201 | PASS |
| 2a | Update while a terminal is open (`8c99fda`) | member | FAST_FORWARDED | FAST_FORWARDED, then UP_TO_DATE | PASS |
| 2b | File in the file API and in the **already-open** terminal | member | visible | terminal: `frontend/` empty before, `k-test.txt` after (no restart) | PASS |
| 7a | GET content | member | ETag = version, no-store | yes | PASS |
| 7b | Two saves with the same If-Match | member | 200, then 409 | 200, then 409 "File changed since you opened it"; first save on disk | PASS |
| 4 | Update with an uncommitted edit | member | 409 | "Commit your changes first" | PASS |
| 4b | Only `package.json` changed (terminal) | member | distinct 409 | "Build files were changed — discard them to update" | PASS |
| 12a | Discard `README.md` | member | 403 | 403 "This path is not shared with you" | PASS |
| 12b | Discard `package.json` | member | 200 | discarded 1, remaining 0; the update is then UP_TO_DATE | PASS |
| 2c | New `frontend/k-main.txt` + root `k-root.json` on main; owner adds `k-root.json` to build files; member update | owner / member | MERGED, both files appear | MERGED `c848a01`; both on disk and in the API; behind 0 (**I3-O1 fixed**) | PASS |
| F-FU1 | Member pushes own branch after the update | member | 200 | `securedev/secureDevUser1/k-live` @ `c848a01`; push to `main` → 403 | PASS |
| 6 | Announcement by owner | owner | 201, in member feed | 201; member feed ANNOUNCEMENT unread; owner's own item read:true | PASS |
| 6b | Member POST / too-long title / unknown field / no session | member / owner / none | 403 / 400 / 400 / 401 | as expected | PASS |
| 3 | Same line changed on main → update | member | 409, only that file, unchanged | 409 `conflictingPaths:["frontend/k-test.txt"]`; HEAD still `c848a01`; no MERGE_HEAD; changes `[]`; file and tree unchanged | PASS |
| 3b | Audit | owner | counts only | "ws-26c379ea: 1 files", "ws-26c379ea: MERGED c848a01", "announcement #4" | PASS |
| — | Feed and sync bodies | both | no file/branch names | 0 matches | PASS |

**Total: 23/23 PASS** (6 in Part 2, 17 in Part 3).

## 3. Bugs

| Id | Severity | Status | Description |
|---|---|---|---|
| K-B1 | High (scope) | **Fixed** before the live check | After an update that hit a conflict and was rolled back, a conflicting file from **outside** the member's folder stayed on disk. **First fix:** the folder limits are re-applied after any merge or rollback. **Final fix:** conflicts are found in memory (`git merge-tree --write-tree`), so on a conflict the files on disk are never touched. A test fails if the in-memory check is disabled. |
| K-B2 | Low | **Fixed** after the live check | `PUT /api/v1/projects/{id}/build-files` answered, and kept, the old `updatedAt` (2026-12-19) after a real change (`["package.json"]` → `["package.json","k-root.json"]`). Cause: only the list of names changed (same owner), so the row itself was clean, Hibernate issued no UPDATE, and `@PreUpdate` never ran. Fix: `replaceFileNames(..., changedAt)` sets `updatedAt` and `updatedBy` explicitly when the list differs (an add, removal or new order); the same list again leaves them unchanged. `@PreUpdate` was removed. Test `ProjectBuildFilesApiTest.updatedAtMovesOnEveryChangeOfTheListAndOnlyThen` fails without the fix. The live project's value moves on the next change. |
| K-T1 | Test flake | **Fixed** | `ToolchainInstallServiceImplTest.failedInstallIsNeverReadyAndLeavesNothingBehind` failed once: an install was marked FAILED before its staging folder was deleted (the same race already fixed for READY). Staging is now deleted before FAILED is set; the `finally` stays as a safety net. The test passed 3 runs, then the full suite. |

## 4. Security confirmations

- Feed, sync-status and update 200 responses contain counts only: no file names, branch names, content or server paths (live check: 0 matches).
- Conflict 409 lists only paths inside the member's folder. A test whose conflict includes `docs/guide.md` returns only `src/App.java`, and the out-of-folder file never appears on disk at any git step.
- Updates, discards, commits, pushes and saves share one per-workspace lock. Tests cover the update waiting for the lock and two concurrent If-Match saves (exactly one wins).
- An update never discards anything; build files only → a distinct 409, and the member discards explicitly.
- Discard is limited to the folder and read-only build files (403 otherwise, audited as ACCESS_DENIED). It uses git checkout/rm/clean, so links are removed rather than followed.
- Announcements: owner only (403 member, 404 outsider), plain text (control and direction characters rejected), unknown fields 400. The audit records the id only, never the text.
- Audit texts contain counts, ids and short commit ids only (test: no code, no out-of-folder paths).
- Git: every command goes through `WorkspaceGitLocation` + `GitCommandRunner`; no token for local operations, hooks off, literal pathspecs.
- Test log leak scan: 0 tokens, cookies, keys, file content, announcement text or temp paths. The live app logs only to the console and was not scanned.

## 5. Cleanup list

**GitHub (made by Ayushman for K, plus the member's pushed branch):**
- On `main`: commit `8c99fda` (adds `frontend/k-test.txt`); the commit adding `frontend/k-main.txt`; the commit adding root `k-root.json`; the commit changing `frontend/k-test.txt` to "Feature K live test - main edit".
- Branch `k-test-branch` @ `0813ac9`.
- Branch `securedev/secureDevUser1/k-live` @ `c848a01` (pushed by the member in F-FU1; it conflicts with `main` on `frontend/k-test.txt`).

**SecureDev:**
- Build files now `["package.json","k-root.json"]`. Revert to `["package.json"]` if `k-root.json` is removed from `main`.
- Notifications 1–5 (4 MAIN_UPDATED, announcement #4) and the member's read marker.
- The member workspace is on `k-live` and 1 commit behind, with a conflict; create a new branch or discard the workspace before the next feature.
- No orphan containers or files were created by K. Feature I's `ws-dcf9754e` / `ws-26c379ea` remain.

## 6. Project status

| Feature | What | Status |
|---|---|---|
| A | GitHub sign-in, users | done |
| B | Shared projects, members, folder shares | done |
| C | Workspaces, file explorer and editor (scoped) | done |
| D | GitHub App installation tokens | done |
| E | Performance: mirrors, bounded workers, virtual threads | done |
| F | Branches, commits, push, pull requests | done (F-FU1 closed in K) |
| G | GitHub webhooks, project disable/enable | done (K-B2 fixed in K) |
| H | Anti-leak: no `.git` in workspaces, read limits, settings, watermark, security events | done |
| I | Browser terminal, hardened containers, mise toolchain store, build files | done (I3-O1 closed in K) |
| I2 | Packages / proxy (L2) | pending |
| I3 | Project services | pending |
| I4 | App preview | pending |
| J | Server hardening | pending |
| **K** | **Update from main, notifications, announcements, safe saves** | **done** |
| T | Pre-push test gate (owner's tests run before push) | pending |

## 7. Open follow-ups

**For J (server hardening):**
- Pending default-branch updates are kept in memory: they're lost on restart (sync-status stays correct; only a MAIN_UPDATED notification can be missed).
- Hibernate logs an ERROR on the unique-key violation in a duplicate-notification race (log noise; the duplicate is correctly refused).
- 90-day notification cleanup (the `created_at` index exists).

**Other:**
- Read-only MySQL checks need a login (see below); this session's `mysql` call used no user or password and was refused.
- Leftover live checks: G-FU1, F-FU2.
- SSE for the feed instead of 60 s polling (later).
- A file save now waits while a push or update holds the workspace lock (by design: no writes in the middle of a merge).
- The terminal image has no `git` (fine: git runs on the server only).

**MySQL read-only access:** the app connects with the user in env var `SECUREDEV_DB_USERNAME` and the password in `SECUREDEV_DB_PASSWORD` (from `.env`, which was not opened), using URL `SECUREDEV_DB_URL` (default `jdbc:mysql://localhost:3306/securedev`). A plain `mysql secureDev` call with no options logs in as the macOS user `ayushmanahlawat` with no password, which MySQL refuses (error 1045). Suggested fix: a separate read-only MySQL user (`GRANT SELECT ON secureDev.*`), with its credentials in a client option file the test runner reads, never in commands or output.
