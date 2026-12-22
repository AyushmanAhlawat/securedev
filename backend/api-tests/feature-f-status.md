# Feature F status pack: branch, commit, push, PR

Run on 2026-12-16 against `http://localhost:8080`. Owner session (AyushmanAhlawat, user 1).
Workspace `ws-dcf9754e` (project 2, AyushmanAhlawat/spendlens). The app runs the Git lockdown build.

## 1. Summary

**Feature F: PASS. 27 of 27 checks passed (after the B1 fix), 1 skipped (member session missing).**
Every security check passed. B1 (duplicate PR returned 502) was fixed and re-verified live on 2026-12-16.

## 2. Results

Common prefix `W` = `/api/v1/workspaces/ws-dcf9754e`. No cookies are shown.

| # | Check | Request | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Signed-in user | GET /api/v1/users/me | 200, AyushmanAhlawat | 200, AyushmanAhlawat (id 1) | PASS |
| 2 | Workspace ready | GET W | READY | 200, READY | PASS |
| 3 | List root files | GET W/files | 200 | 200 (frontend, sample-data, .gitignore, README.md) | PASS |
| 4 | Read README | GET W/files/content?path=README.md | 200 | 200 | PASS |
| 5 | Create branch | POST W/branches `{"name":"f-test"}` | 201, `securedev/AyushmanAhlawat/f-test` | 201, same name, base `main` | PASS |
| 6 | Edit README | PUT W/files/content?path=README.md | 200 | 200, added `SecureDev F test 2026-12-16T09:58:37Z` | PASS |
| 7 | Changes | GET W/changes | README.md MODIFIED | `[README.md, MODIFIED]` | PASS |
| 8 | Diff | GET W/diff?path=README.md | shows the added line | `+SecureDev F test 2026-12-16T09:58:37Z` | PASS |
| 9 | Commit | POST W/commits (message, paths [README.md]) | 201 + SHA | 201, `d23689890210fdda625965724b0ea2f93f946097` | PASS |
| 10 | Push | POST W/push `{"branchName":"securedev/AyushmanAhlawat/f-test"}` | 200, same SHA | 200, same SHA | PASS |
| 11 | Branch on remote | (push result + PR creation) | push OK | push 200 and PR #1 opened from it (GitHub accepted the head branch) | PASS |
| 12 | Push `main` | POST W/push `{"branchName":"main"}` | 403 | 403, ACCESS_DENIED "default branch: main" | PASS |
| 13 | Push someone else's branch | POST W/push `{"branchName":"securedev/someoneelse/x"}` | 403 | 403, ACCESS_DENIED "branch not owned: …" | PASS |
| 14 | Invalid branch names | POST W/branches `../evil`, `-x`, `a b`, `x.lock`, 51×`a` | 400 each | 400 ×5 | PASS |
| 15 | Duplicate branch | POST W/branches `{"name":"f-test"}` | 409 | 409 | PASS |
| 16 | Bad commit message | POST W/commits, message `""` / 501 chars | 400 / 400 | 400 / 400 | PASS |
| 17 | Bad paths | POST W/commits and GET W/diff with `../pom.xml`, `/etc/passwd`, `.git/config` | 400/403, never 200 | 400 ×6 | PASS |
| 18 | Nothing to commit | POST W/commits `{"message":"nothing"}` | report | 409 ("No changes to commit" in code; the body doesn't show it, see note) | PASS |
| 19 | Unknown workspace | All 6 F routes on `/api/v1/workspaces/ws-00000000/...` | 404 | 404 ×6 | PASS |
| 20 | No cookie | All 6 F routes on W | 401 | 401 ×6 | PASS |
| 21 | Workspace .git/config | read-only check | no token / extraheader / x-access-token / URL creds | none found; origin = plain `https://github.com/AyushmanAhlawat/spendlens.git`; 0 files in `.git` with token-like text | PASS |
| 22 | Author / committer | `git log -1` in workspace | member noreply / SecureDev | `AyushmanAhlawat <160590161+AyushmanAhlawat@users.noreply.github.com> \| SecureDev <securedev@users.noreply.github.com>` | PASS |
| 23 | Audit trail | GET /api/v1/projects/2/audit-events | BRANCH_CREATED, COMMIT_CREATED, BRANCH_PUSHED, ACCESS_DENIED; no secrets | all present (ids 27, 30, 31, 32, 33); 0 events with token or file content | PASS |
| 24 | DB row | `SELECT * FROM workspace_branches` | 1 row, owner = 1 | 1 row: project 2, `securedev/AyushmanAhlawat/f-test`, base main, owner 1, ws-dcf9754e | PASS |
| 25 | Open PR (approved by Ayushman) | POST W/pull-requests (head f-test → base main) | 201, number + URL; audit | 201, PR #1; PULL_REQUEST_OPENED "… -> main PR #1" (id 34) | PASS |
| 26 | Same PR again | POST W/pull-requests (same head/base) | 409 | first run: **502** (B1). Re-test after fix, with PR #2 open: **409** | PASS (fixed) |
| 27a | Base = head | POST W/pull-requests, baseBranchName = head | 400/409 | 400 | PASS |
| 27b | Missing base | POST W/pull-requests, baseBranchName `no-such-base-branch` | 400/404 | 400 | PASS |
| 28 | Member on owner's branch | needs `backend/.api-test-session-member` | 403/404 | file missing | SKIPPED |

Rows 27a and 27b count as one check (#27).

## 3. Bugs found

### B1: a duplicate PR returns 502 instead of 409 (FIXED, verified live 2026-12-16)

- **Fix:** `WorkspaceChangeServiceImpl.openPullRequestOnGithub` now maps GitHub errors by status code: 422 → 409; 403/404 → 502 with the permission hint; anything else → 502.
- **Live re-test:** an earlier re-test returned 201 and opened PR #2, because PR #1 had already been closed; GitHub only refuses a duplicate while one is open. With PR #2 open, the same request returned **409** `{"status":409,"error":"Conflict",...}`.

Original report:
- **Request:** `POST /api/v1/workspaces/ws-dcf9754e/pull-requests` `{"title":"SecureDev Feature F API test","branchName":"securedev/AyushmanAhlawat/f-test","baseBranchName":"main"}`, sent after PR #1 already existed.
- **Status:** 502
- **Body:** `{"timestamp":"2026-12-16T10:05:29.498Z","status":502,"error":"Bad Gateway","path":"/api/v1/workspaces/ws-dcf9754e/pull-requests"}`
- **Likely cause (not verified):**
  - `WorkspaceChangeServiceImpl.openPullRequestOnGithub` maps GitHub's 422 to 409 by catching `HttpClientErrorException.UnprocessableEntity`.
  - The project runs on Spring Boot 4.1 / Spring Framework 7, where status 422 was renamed "Unprocessable Content". There, `RestClient` probably throws a different subclass (`HttpClientErrorException.UnprocessableContent`, or the plain `HttpClientErrorException`).
  - The catch therefore misses, and the general `RestClientException` handler returns 502 "does the App have 'Pull requests: write'?". That message is wrong here: PR #1 proves the permission works.
  - `WorkspaceChangeApiTest` didn't catch this because its mock throws `UnprocessableEntity` directly.
  - Fix idea (not applied): catch `HttpClientErrorException` and check `getStatusCode().value() == 422`.
  - The server log should show which exception it was.
- **No harm done:** GitHub still refused the duplicate. Only one PR exists and only one PULL_REQUEST_OPENED event was recorded.

### Observation, not a bug: error bodies have no message
Responses include only `status` and `error`, never the safe `ResponseStatusException` reason (e.g. "No changes to commit", "A branch with this name already exists"). This is Spring Boot's default (`server.error.include-message=never`). The UI will need either that setting or an error handler to show useful messages.

## 4. Security confirmations

- **Token-free workspace.** `ws-dcf9754e/.git/config` has no extraheader, `x-access-token`, `ghs_`/`ghp_`/`github_pat_`, Authorization line, URL credentials or credential helper. No file under `.git` contains token-like text. Origin is a plain `https://github.com/...` URL.
- **Author/committer.** The author is the member's GitHub noreply address; the committer is `SecureDev <securedev@users.noreply.github.com>`.
- **Blocked pushes.**
  - Push to `main` and to an unregistered branch: 403, both audited as ACCESS_DENIED.
  - Invalid branch names and traversal paths: 400.
  - Unknown workspace: 404.
  - No session: 401.
- **No merge route.** POST `…/pull-requests/1/merge`, `…/merge`, `…/pull-requests/1/approve`, `…/pull-requests/1/close`, PUT and DELETE `…/pull-requests/1` all return 404. Only POST `/pull-requests` (open) exists.
- **Git lockdown works live.** Push and the PR base check ran on the locked-down git env (no system/global config, no credential helper, empty HOME) and succeeded with the App token alone.
- **No secrets anywhere visible.** No token or file content appears in audit descriptions or API responses.

## 5. Created on GitHub (for cleanup)

| What | Value |
|---|---|
| Repo | AyushmanAhlawat/spendlens |
| Branch | `securedev/AyushmanAhlawat/f-test` (commit `d23689890210fdda625965724b0ea2f93f946097`) |
| Pull request | #1: https://github.com/AyushmanAhlawat/spendlens/pull/1 (closed before the B1 re-test) |
| Pull request | #2: https://github.com/AyushmanAhlawat/spendlens/pull/2 (opened by the first B1 re-test; open) |
| README test line | `SecureDev F test 2026-12-16T09:58:37Z` (only on the branch; `main` unchanged) |

Cleanup on GitHub (by Ayushman): close PR #2 (and #1 if still open) without merging, then delete the branch.
The SecureDev side keeps the `workspace_branches` row (id 1); delete it only if you decide to.

## 6. Project status

| Area | Done | Tested | Status / notes |
|---|---|---|---|
| Base (Spring Boot, MySQL, sessions) | Done | Tested | |
| A–C (projects, sharing, files, audit) | Done | Tested (full A–D API run) | Known: a removed route returns 403 instead of 404 for anonymous calls (`anyRequest().authenticated()`) |
| D (identity-only OAuth, GitHub App, REPOSITORY_CLONED) | Done | Tested | |
| E (async workspace prep, mirrors, bounded executor) | Done | Tested | |
| F (branch, commit, push, PR) + Git lockdown | Done | Tested | B1 fixed and verified; member test pending |
| G | Pending | Pending | Not started |
| H | Pending | Pending | Not started |
| I | Pending | Pending | Not started |
| J | Pending | Pending | Includes the logging review |
| UI | Pending | Pending | Needs the error-message decision above |

### Open follow-ups
- **Member tests.** Save `backend/.api-test-session-member` (secureDevUser1) and re-run #28. Also cover member push/commit outside their folder and on the owner's workspace.
- **A/B Postman collection.** Not created yet.
- **CSRF.** Session-cookie POST/PUT routes need a CSRF decision before the UI ships.
- **Flyway.** The schema is still created by Hibernate (e.g. `workspace_branches`); move to versioned migrations.
- **Logging review (J).** Confirm no tokens or secrets reach logs in production config. Git failure tails are now redacted, and token rejections log only the fixed message.
- **Error bodies.** Decide whether to return safe reason messages.
