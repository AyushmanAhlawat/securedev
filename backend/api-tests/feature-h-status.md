# Feature H status pack: anti-leak

Run on 2026-12-16 against `http://localhost:8080`.
- Owner: AyushmanAhlawat (user 1), session `backend/.api-test-session`.
- Member: secureDevUser1 (user 2), session `backend/.api-test-session-member`.
- Project 2 (AyushmanAhlawat/spendlens).
- No cookies, tokens or file contents are shown.

## 1. Summary

**Feature H: PASS. 56 of 56 live checks passed (18 + 24 + 14). `mvn test`: 106/106.**
- No bugs found in the live run.
- Two problems found during development were fixed before the checkpoints (section 4).
- O3 from Feature G (error messages) is fixed and verified live.

| Part | What | Live result |
|---|---|---|
| 0 + 1 | Safe error messages; no `.git` in any workspace; startup migration; deletion service | 18/18 |
| 2 | `.git` paths refused everywhere; no-store/nosniff headers; read limit; member removal deletes their workspace | 24/24 |
| 3 | Project anti-leak settings; workspace policy with watermark; browser security events | 14/14 |

Not tested live (covered by unit tests):
- The bulk-read alert (needs 200 distinct files).
- Migration failure handling (needs a broken `.git` folder).
- The security-event rate limit (31 reports).
- The commit path check behind the branch check.

## 2. Results

### Part 0 + Part 1: error messages and no `.git` in workspaces (checkpoint 1)

`mvn test`: 95/95. Live: **18 of 18 PASS**.

`W` = `/api/v1/workspaces/ws-dcf9754e` (owner).

| # | Check | Request / method | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Session | GET /api/v1/users/me | 200 | 200, AyushmanAhlawat | PASS |
| 2 | Startup migration | disk + DB | `ws-dcf9754e` moved to the store | `git-workspace-stores/ws-dcf9754e.git` exists; workspace READY | PASS |
| 3 | No `.git` in the workspace | `ls -a workspaces/ws-dcf9754e` | none | `.gitignore frontend README.md sample-data` only | PASS |
| 4 | Branches survived | read-only git on the store | on f-test @ d236898 | on `securedev/AyushmanAhlawat/f-test` @ d236898, main @ c39f7c2 | PASS |
| 5 | Workspace | GET W | 200 READY | 200 READY | PASS |
| 6 | Files | GET W/files | 200, no `.git` | 200: frontend, sample-data, .gitignore, README.md | PASS |
| 7 | Changes | GET W/changes | 200 | 200 `[]` | PASS |
| 8 | `.git` path | GET W/files/content?path=.git/config | 4xx | 404 "Path not found" | PASS |
| 9 | 409 shows message (O3) | POST W/branches `{"name":"f-test"}` | 409 + message | 409 "A branch with this name already exists" | PASS |
| 10 | 404 shows message | GET /api/v1/workspaces/ws-00000000 | 404 + message | 404 "Workspace not found" | PASS |
| 11 | No token on disk | grep store + work tree | none | plain GitHub URL in store config; 0 token-like files | PASS |
| 12 | Create branch | POST W/branches `{"name":"h-test"}` | 201 | 201, `securedev/AyushmanAhlawat/h-test` from main | PASS |
| 13 | Edit README | PUT W/files/content?path=README.md | 200 | 200, `+SecureDev H test 2026-12-16T16:40:51Z` | PASS |
| 14 | Commit | POST W/commits | 201 | 201, `7def20b0d90cf0571fd9cc61bc25995529912635` | PASS |
| 15 | Push (approved by Ayushman) | POST W/push (h-test) | 200, same SHA | 200, `7def20b…` | PASS |
| 16 | Layout after push | disk | no `.git`, no token | as expected | PASS |
| 17 | Author / committer | git log | member noreply / SecureDev | `AyushmanAhlawat <160590161+…noreply>` / `SecureDev <securedev@…noreply>` | PASS |
| 18 | Audit + DB | SQL | events + branch row | audit 51–55 BRANCH_CREATED … BRANCH_PUSHED; `workspace_branches` row 2 | PASS |

### Part 2: access and read limits (checkpoint 2)

`mvn test`: 100/100. Live: **24 of 24 PASS**.

`M1` = `/api/v1/workspaces/ws-a01f9df2` (member, later deleted).

| # | Check | Request (account) | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Sessions | GET /api/v1/users/me (owner, member) | 200 ×2 | 200 user 1, 200 user 2 | PASS |
| 2 | Invite | POST /api/v1/projects/2/members `{"githubLogin":"secureDevUser1","sharedFolderPath":"frontend"}` (owner) | 201 | 201, member 4 | PASS |
| 3 | Member workspace | POST /api/v1/workspaces `{"sharedProjectId":2}` (member) | 202 → READY | 202 `ws-a01f9df2`, READY in ~1 s | PASS |
| 4 | Only the share on disk | `find workspaces/ws-a01f9df2` | only `frontend` | `frontend/.gitkeep` only; sparse pattern `/frontend/` | PASS |
| 5 | Store outside the work tree | `ls git-workspace-stores` | store exists | `ws-a01f9df2.git` | PASS |
| 6 | Member listing | GET M1/files, ?path=frontend | only the share | `[frontend]`, `[frontend/.gitkeep]` | PASS |
| 7 | Read inside the share | GET M1/files/content?path=frontend/.gitkeep | 200 | 200 | PASS |
| 8 | Read outside the share | README.md, list sample-data | 403 | 403 ×2 + ACCESS_DENIED | PASS |
| 9 | Escape into another workspace | ?path=../ws-dcf9754e/README.md | 400 | 400 "Path is outside the workspace" | PASS |
| 10 | `.git` list + read | `.git`, `.git/config`, `.GIT/config`, `frontend/../.git/HEAD`, `.git/../frontend/.gitkeep` | 400/404 | 404 ×10 | PASS |
| 11 | `.git` diff | same 5 | 400/404 | 400 ×5 | PASS |
| 12 | `.git` save | PUT ?path=.GIT/config | 400/404 | 404 | PASS |
| 13 | `.git` commit | POST M1/commits paths `[".git/config"]` | refused | 403 (on `main`, the branch check comes first; the 400 path check is unit-tested) | PASS |
| 14 | Headers | GET M1/files, GET M1/files/content | no-store + nosniff | `Cache-Control: no-store`, `X-Content-Type-Options: nosniff` (one each) | PASS |
| 15 | Read limit (default 60/min, not lowered) | 63 quick reads of frontend/.gitkeep | 429 after 60 | 60 reads succeeded (60 FILE_OPENED), the rest 429 "Too many file reads. Please wait a minute and try again." | PASS |
| 16 | Limit audited once | SQL | one event | 1 × FILE_READ_LIMITED "over 60 file reads per minute" | PASS |
| 17 | Remove member (approved by Ayushman) | DELETE /api/v1/projects/2/members/4 (owner) | 204 | 204 | PASS |
| 18 | Member's workspace deleted | disk + DB | row, work tree, store gone | all three gone | PASS |
| 19 | Removal audited | SQL | PROJECT_MEMBER_REMOVED + WORKSPACE_DELETED | 126 PROJECT_MEMBER_REMOVED, 127 WORKSPACE_DELETED `ws-a01f9df2` (actor 1) | PASS |
| 20 | Owner untouched | GET W/files (owner) + disk | 200, files and store kept | 200; `ws-dcf9754e` and its store intact | PASS |
| 21 | Removed member locked out | GET M1, GET M1/files, GET /api/v1/projects/2 (member) | 404 | 404 ×3 | PASS |
| 22 | Re-invite | POST /api/v1/projects/2/members (same body, owner) | 201 | 201, member 5, `frontend` | PASS |
| 23 | Fresh workspace | POST /api/v1/workspaces (member) | new id, READY | `ws-6c667015` (new id), READY | PASS |
| 24 | Fresh workspace sparse | disk + GET files | only `frontend` | `frontend/.gitkeep` only; store `ws-6c667015.git`; listing `[frontend]` | PASS |

Not tested live: the bulk-read alert (200 distinct files; spendlens has only a few). It's covered by `WorkspaceFileReadLimiterImplTest`.

### Part 3: settings and events for the UI (final check)

`mvn test`: 106/106. Live: **14 of 14 PASS**.

`M2` = `/api/v1/workspaces/ws-6c667015` (member's fresh workspace).

| # | Check | Request (account) | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Sessions | GET /api/v1/users/me (owner, member) | 200 ×2 | 200 user 1, 200 user 2 | PASS |
| 2 | Defaults (no row yet) | GET /api/v1/projects/2/anti-leak-settings (member) | 10, watermark on | `copyLineLimit 10`, `watermarkEnabled true`, `updatedAt null` | PASS |
| 3 | Owner sets copy limit 5 | PUT …/anti-leak-settings `{"copyLineLimit":5,"watermarkEnabled":true}` (owner) | 200 | 200, 5 / true | PASS |
| 4 | Member sees 5 | GET …/anti-leak-settings (member) | 5 | 5 / true | PASS |
| 5 | Member policy | GET M2/anti-leak-policy (member) | 5 + own login + server time | `{"copyLineLimit":5,"watermarkEnabled":true,"watermarkText":"secureDevUser1 · 2026-12-16T18:17:28Z"}` (local UTC clock: 18:17:28Z) | PASS |
| 6 | Member can't change settings | PUT …/anti-leak-settings (member) | 403 | 403 "Only the project owner can change the anti-leak settings" | PASS |
| 7 | Range check | PUT copyLineLimit 201 (owner) | 400 | 400 "Invalid value for field(s): copyLineLimit" | PASS |
| 8 | Policy is per workspace owner | GET M2/anti-leak-policy (owner) | 404 | 404 "Workspace not found" | PASS |
| 9 | Security event | POST M2/security-events `{"type":"COPY_BLOCKED","count":2}` (member) | 202 + audit | 202; audit 134 BROWSER_SECURITY_EVENT "COPY_BLOCKED x2" (actor 2, project 2) | PASS |
| 10 | Unknown type | `{"type":"SCREENSHOT","count":1}` | 400 | 400 | PASS |
| 11 | Extra field (no content accepted) | `{"type":"COPY_BLOCKED","count":1,"copiedText":"leak-marker-xyz"}` | 400, not stored | 400 "Invalid value for field(s): unknownFields"; 0 audit rows contain the marker | PASS |
| 12 | Count out of range | `{"type":"FOCUS_LOST","count":0}` | 400 | 400 "Invalid value for field(s): count" | PASS |
| 13 | Settings audited | SQL | one change | audit 133 ANTI_LEAK_SETTINGS_CHANGED "copyLineLimit 10 -> 5, watermark on -> on" (actor 1); refused PUTs not recorded | PASS |
| 14 | Table + row | DESCRIBE / SELECT project_anti_leak_settings | unique project id, plain columns | `shared_project_id` UNI; row: limit 5, watermark 1, updated by user 1 | PASS |

## 3. Bugs found

**None in the live run.** Found and fixed during development (before any checkpoint):
- **Unknown JSON fields were accepted.** `@JsonIgnoreProperties(ignoreUnknown = false)` doesn't override Spring Boot's global "ignore unknown". A test caught `{"extra":1}` returning 200. Both new request records now collect extra fields into a map that validation requires to be empty (400, value never echoed).
- **Server paths in git error messages.** git failure output (e.g. "Cloning into '/Users/...'") reached exception messages and the preparation warning log. Absolute paths are now replaced with `[PATH]`.

Observations (not bugs):
- **H-O1 (resolved 2026-12-22):** the folders were gone when re-checked during O1; only the 2 live workspaces remain (now in `data/1/`). Originally: 8 workspace folders in `backend/workspaces/` had no DB row (leftovers from earlier runs). Two of them still have old `.git` folders. Migration correctly ignores them (it only handles READY rows). See cleanup.
- **H-O2:** read and event limits are in memory, per server: they reset on restart and aren't shared if SecureDev ever runs on several servers.
- **H-O3:** the read limit covers file content reads only. Listings and diffs aren't counted (diffs show changed lines only).

## 4. Changes to the spec (explained at the checkpoints)

1. **No `--filter`:** git ignores it for local clones, and later blob fetches would go to GitHub without a token, so it's a normal local clone (decision 2).
2. **Non-cone sparse checkout (`/<folder>/`):** cone mode always writes top-level files (README.md) to disk.
3. **Server paths redacted:** absolute paths in git error output become `[PATH]` before reaching exception messages or logs.
4. **Workspace root is a setting** (`securedev.git.workspace-root-directory`, default `workspaces`), so tests and the deletion root check use the same root.
5. **Unmigrated workspaces aren't wiped:** a workspace that still has an old `.git` folder is marked FAILED on retry, never deleted.
6. **Live share is `frontend`:** spendlens has no top-level `src`, so the live member share is `frontend` (agreed with Ayushman).
7. **`.git` status codes:** `.git` paths return 404 in list/read/save (existing tests expect 404) and 400 in diff/commit. Both are within the "400/404" requirement.
8. **Extra setting `securityEventsPerMinute`** (default 30, 0 disables) in `AntiLeakProperties`, for the H12 rate limit.
9. **Watermark text is null when the watermark is off.**

## 5. Security confirmations

- **No `.git` in any workspace.**
  - New clones use `--separate-git-dir` and the `.git` pointer file is deleted; the clone fails if any `.git` entry remains.
  - Live: `ws-dcf9754e` (migrated), `ws-a01f9df2` and `ws-6c667015` have no `.git`; their stores are in `git-workspace-stores/`.
- **git can't be redirected.** GIT_DIR/GIT_WORK_TREE come only from the workspace location. Inherited or caller-supplied GIT_DIR, GIT_WORK_TREE, GIT_INDEX_FILE, GIT_COMMON_DIR and the object-directory variables are removed (unit test). The Feature F lockdown is unchanged.
- **Folder members get only their folder on disk.**
  - Sparse pattern `/frontend/`: README.md, sample-data and every other path are never written to the member's workspace.
  - Listing shows only `frontend`; reads outside it get 403 and are audited.
- **`.git` refused in every form** (`.GIT`, `.Git`, `x/../.git`, `.git/../x`) on list, read, save, diff and commit.
- **File responses are never cached.** `Cache-Control: no-store` and `X-Content-Type-Options: nosniff` (one of each, live).
- **Mass reading slowed and flagged.**
  - 60 reads/min per user, then 429 with one FILE_READ_LIMITED per minute.
  - BULK_READ_SUSPECTED once per window at 200 distinct files.
  - Audit text holds limits only, never paths.
- **Removed members lose their copy.**
  - The workspace row, files and git store are deleted after the removal commits; WORKSPACE_DELETED is audited; the owner's workspace is untouched.
  - Deletion refuses anything outside the two root folders, including through symlinks (unit tests).
  - Pushed branches and `workspace_branches` rows are kept (decision 6).
- **Browser events carry no content.** Only 4 fixed types + a count; extra fields are rejected and never stored (live marker check: 0 rows). Reports are rate-limited.
- **Watermark** = GitHub login + server time; never an email.
- **Safe errors (O3).**
  - Every API error is `{status, error, message, path}` with a fixed or safe message.
  - Validation errors name fields only.
  - A 500 shows "Unexpected server error" and logs the exception class only.
  - `server.error.include-message`/`include-stacktrace` are still `never`.
- **No secrets in tests or audit.** The final test log has 0 token-like strings, 0 server paths in WARN/ERROR lines and 0 test file contents. No new audit row contains a path to server files, a token or file content.

## 6. Cleanup

On GitHub (by Ayushman):

| What | Value | Action |
|---|---|---|
| Branch | `securedev/AyushmanAhlawat/h-test` (commit `7def20b`, README test line) | delete |
| From Feature F/G (still open) | PR #2 (https://github.com/AyushmanAhlawat/spendlens/pull/2), branch `securedev/AyushmanAhlawat/f-test`, commit `73d71f4` on main | close / delete / revert as listed in feature-g-status.md |

On the SecureDev server (only with Ayushman's OK):

| What | Notes |
|---|---|
| Folders without a DB row in `backend/workspaces/` | `ws-0d2cc51b`, `ws-15b3d12c`, `ws-27b339b1`, `ws-337d80e2`, `ws-a7e0d8e3`, `ws-eef3f3f6`; plus `ws-d33e6f18` and `ws-e0b3bb7a`, which still have old `.git` folders (old clones from earlier runs; nothing in the DB points to them) |
| Test data kept | `project_anti_leak_settings` row for project 2 (limit 5); secureDevUser1 is member 5 of project 2 (`frontend`) with workspace `ws-6c667015`; `workspace_branches` rows 1–2; audit rows from this run |

## 7. Project status

| Area | Done | Tested | Status / notes |
|---|---|---|---|
| Base (Spring Boot, MySQL, sessions) | Done | Tested | |
| A–C (projects, sharing, files, audit) | Done | Tested | Known: removed route returns 403 instead of 404 for anonymous calls |
| D (OAuth identity, GitHub App) | Done | Tested | |
| E (async workspace prep, mirrors) | Done | Tested | Workspaces now use the H layout |
| F (branch, commit, push, PR) + Git lockdown | Done | Tested | B1 fixed; F flow re-verified on the H layout (h-test push) |
| G (GitHub webhooks) | Done | Tested | O1, O3 fixed; O2, O4 open |
| H (anti-leak) | Done | Tested | 56/56 live, 106/106 tests; H-O1 resolved; H-O2, H-O3 open |
| I | Pending | Pending | Not started |
| J | Pending | Pending | Logging review |
| UI | Pending | Pending | Can now read error messages, the anti-leak policy and report security events |

### Open follow-ups
- **UI enforcement.** The browser must apply `copyLineLimit`, the watermark, print/devtools handling, and report events to the new route. The server only provides the policy and records events.
- **H-O1 cleanup.** Resolved: nothing left to delete (re-checked during O1).
- **G-O2.** Open workspaces still don't pick up new `main` commits (needs a sync/re-prepare design).
- **H-O2.** If SecureDev runs on more than one server, move the read/event limits to a shared store.
- **Member tests left from F.** A member push on their own branch is now possible with the member session (F #28).
- **Flyway.** New tables (`project_anti_leak_settings`) are still created by Hibernate; G-O4 (`failure_reason` rename) fits here.
- **CSRF.** Session-cookie POST/PUT routes (now including settings and security events) need a CSRF decision before the UI ships.
- **Logging review (J).**
  - The generated-password startup line.
  - Audit flooding by GITHUB_WEBHOOK_REJECTED.
  - Confirm git path redaction covers all log lines.
