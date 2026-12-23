# SecureDev — feature status (2026-12-22, evening)

Sources: `CLAUDE.md`, `docs/project-notes.md`, `backend/api-tests/feature-*-status.md`, the code, git, and the latest
results. The suite was not re-run for this report.
- **Backend gate:** 422 run, 0 failures, 0 errors, 3 skipped; leak scan clean (after O1-B2/B3).
- **Frontend:** build and lint pass; there are no frontend tests yet.

## Git

| Commit | Content | Pushed |
|---|---|---|
| `b7a27cc` | Feature O1 in progress (A–K, I–I4, C2 Parts 1–2 + security fix) | No |
| `5102224` | Feature O1: Flyway, companies, tenant scoping, company folders (+O1-B1..B3 fixes) | No |
| `d0bfe15` | Frontend Part 3: import, API module, auth pages (O2 contract), legacy GitHub link, local QR | No |

- **Branch and remote:** branch `master`, no remote configured (`git remote -v` is empty), so nothing is pushed.
- **Working tree:** this file and `docs/project-notes.md` are changed and not committed.

## 1. Progress by step

| Feature / part | Status | Done in (commit) | Tests | Open items (IDs) | Blocked by |
|---|---|---|---|---|---|
| Base (Spring Boot, errors, security config, images) | Done | `b7a27cc` | context load; gate green | CSRF decision | — (O2 turns CSRF on) |
| A Sign-in (GitHub OAuth) | Done; replaced in O2 | `b7a27cc` (O1 change in `5102224`) | `LegacyGithubSignInFlowApiTest` (2) | — | — |
| B Projects, members, shared folders | Done | `b7a27cc` | `ProjectSharingApiTest` and others | A/B Postman collection | — |
| C Workspaces, explorer, read/save | Done | `b7a27cc` | preparation, deletion, file API tests | — | — |
| D GitHub App installation tokens | Done | `b7a27cc` | githubapp tests | per-company installation | O4 |
| E Mirrors, bounded workers, virtual threads | Done | `b7a27cc` | mirror service tests | — | — |
| F Branches, commits, push, PRs | Done | `b7a27cc` | `WorkspaceChangeApiTest` and others | F-FU2 (live check), error-body decision | live check in O5 |
| G Webhooks | Done | `b7a27cc` | webhook API/processing tests | G-FU1 (G-O4 done: V7) | O4 (company from installation) |
| H Anti-leak | Done | `b7a27cc` | anti-leak tests | H-O2 (in-memory limits → J), H-O3 (listings not counted) | J / decision |
| I Terminal, containers, toolchains, build files | Done | `b7a27cc` | terminal / container / toolchain tests | I2-O4 (slow terminal under fork bomb) | — |
| K Update from main, notifications, If-Match | Done | `b7a27cc` | sync / notification tests | pending updates in memory, 90-day cleanup (J) | J |
| I2 Packages without internet | Done | `b7a27cc` | package gateway / request-log tests | — | — |
| I3 Project services, setup commands | Done | `b7a27cc` | services / setup tests | — | — |
| I4 App preview | Done | `b7a27cc` | `PreviewDockerTest` (7) and others | — | — |
| C2 Part 1 create file/folder | Done | `b7a27cc` | creation API tests | status pack after Part 3 | — |
| C2 Part 2 run setup again | Done | `b7a27cc` | `WorkspaceSetupRerunApiTest` | — | — |
| C2 security fix (file helper, git pause, B4, G4) | Done | `b7a27cc` | race probes (real Docker), helper checks | C2-G5 (amd64 openat2 unverified) | VPS |
| C2 Part 3 rename/delete (+ 2 fixes) | Built, checkpoint pending | `feature/files-rename-delete` | `WorkspaceFileRenameDeleteApiTest`, Docker helper + race probes, setup pause tests | live check (`docs/manual-checks.md`), `feature-c2-status.md` | — |
| O1 Flyway, companies, tenant scoping, folders, labels | **Done, live** | `b7a27cc` + `5102224` | below | none | — |
| O2 Accounts, sign-in, MFA, sessions, CSRF | Not started | — | — | — | — |
| O3 Roles, permissions, invites | Not started | — | — | — | O2 |
| O4 GitHub per company | Not started | — | — | G-O4 | O2/O3 |
| O5 Isolation tests + live check | Not started | — | — | F-FU2, G-FU1 | O1–O4 |
| Frontend Part 3 import + auth pages | **Done** | `d0bfe15` | build + lint (no unit tests) | below | O2 for the real flow |
| Frontend: home / workspace on real APIs | Not started | — | — | home uses sample data | — |
| T Pre-push test gate | Not started | — | — | — | planned after frontend |
| J Hardening | Not started | — | — | about 17 items in project-notes | planned before VPS |
| DB audit | Partial | `5102224` (FK/delete rules) | `SchemaMigrationTest` | EXPLAIN index review | J (after O) |
| VPS deployment | Not started | — | — | see go-live list | O, T, J, C2-G5, backups |

**O1 details:**
- **Live:** live database at Flyway v3 (V1 baseline, then V2 and V3 applied, Hibernate validated); 9 folders moved into `data/1/`.
- **Restarts:** clean, with both package proxies healthy.
- **Bugs fixed:** O1-B1 (container row cascade), O1-B2 (shared proxies audited as system events), O1-B3 (node_modules exclude ran without a company).
- **Tests:**
  - `SchemaMigrationTest` (3; MySQL variant passed on 8.4.13 and 26.7.0);
  - `LiveBaselineMigrationMysqlTest` (passed on 26.7.0);
  - `TenantRepositoryRulesTest` (3);
  - `WorkspaceFolderMigrationImplTest` (3);
  - `LegacyGithubSignInFlowApiTest` (2);
  - `StartupJobsTest` (1).

**Frontend Part 3 details:**
- **What's in it:** the React 19 + Vite + Tailwind v4 app; one API module (credentials, one `ApiError`, XSRF-ready); sign-up (4 steps) and sign-in (2 steps) wired to the O2 contract; the session guard on `/home` and `/workspace`; the legacy GitHub link behind `VITE_LEGACY_GITHUB_SIGNIN`; the QR drawn locally (`qrcode`); TypeScript ~6.0.2.
- **Before O2:** every auth call shows "Sign-in is being upgraded" (the 403/404 mapping, to be removed in O2).

## 2. What we can develop next

| Candidate | What it delivers to a user | Effort | Depends on | Unblocks | Risk if delayed |
|---|---|---|---|---|---|
| O2 Accounts, sign-in, MFA, sessions, CSRF | Real company accounts: sign-up, email check, authenticator, password + code sign-in, session list and revoke, password reset; CSRF on | L | O1 (done); Mailpit container; Argon2/mail dependencies (approved) | O3, O4, O5; the frontend's real sign-in; removing the legacy GitHub link | The frontend stays on the legacy link; CSRF stays off; no one outside DM Infotech can join |
| O3 Roles + invites | Owners invite by email with a role and project/folder access; custom roles; one permission check | M–L | O2 | O4 (`github.manage`), O5, real team onboarding | Existing users stay INVITED with no invite link; "project owner" checks stay hard-coded |
| O4 GitHub per company | Each company connects its own GitHub App installation; webhooks routed by company; a user links their GitHub account | M | O2, O3 | O5; a second real company | Webhooks still route by installation across companies; G-O4 stays open |
| O5 Isolation tests + live check | Proof that companies never see each other's data (every endpoint → 404 across companies) | M | O1–O4 | VPS go-live; `feature-o-status.md` | Cross-tenant leaks found late (at go-live or by customers) |
| C2 Part 3 (rename/delete) + 2 fixes | Rename and delete files and folders from the editor; no idle stop while editing; setup never fails during a git pause | M | the file helper (done); company scoping (done) | The workspace UI's explorer; the C2 status pack | The UI file tree stays create-only; a rare false setup failure during a pause |
| Frontend: home / dashboard on real APIs | The signed-in home shows real projects, feed and activity instead of sample data | S–M | APIs exist today (`/projects`, `/me/feed`, audit) | A usable app for the current two accounts | The home page shows sample data to real users |
| Frontend: workspace (explorer, editor, terminal, changes, preview) | The core product in the browser: files, editor, terminal, commit and push, previews | L | backend APIs (done); C2 Part 3 for rename/delete; O2 for the final sign-in | Real use without curl; T's UI checks | No real end-user product; the backend goes unexercised by a UI |
| T Pre-push test gate | Pushes run the project's tests first; a failing push is blocked | M | workspace / push (done); frontend for its display | Go-live quality bar | Broken code can reach shared branches |
| J items (TLS, Redis state, rootless Docker, Linux ownership, logging, limits) | A server that is safe to put on the internet | L (many S items) | O done (several items touch sessions and tenants) | VPS deployment | Go-live slips; in-memory state breaks on a second server |
| DB EXPLAIN review | Index check of the real queries (now all company-scoped) | S | O1 (done); realistic data volume | J performance items | Slow queries surface only with more companies and data |

## 3. Recommendation for the next 3 steps

1. **O2:** everything else in O (and the frontend's real sign-in) waits on accounts, sessions and CSRF. It is the critical path.
2. **O3:** invites are the only way existing INVITED users (and new team members) get a password and authenticator. Roles replace the hard-coded owner checks before more features build on them.
3. **Frontend home/dashboard on real APIs (S–M) in parallel with O4,** or right after O3. It gives the first real UI on today's endpoints with little risk, while O4 and O5 finish the tenant work.

## 4. Inconsistencies noticed

- **CLAUDE.md** still describes sign-in as saving `JSESSIONID` after GitHub sign-in (true until O2), but its "Feature names" list has no **O** and no "Frontend Part 3".
- **`backend/api-tests/feature-h-status.md`** still lists H-O1 (8 orphan workspace folders) as open. They no longer exist: only the 2 live workspaces remain, now in `data/1/`.
- **`frontend/README.md`:**
  - It lists the signed-in routes as "to be protected", but they are protected now.
  - It doesn't list the new routes (`/login/verify`, `/signup`, `/signup/verify-email`, `/signup/company`, `/signup/authenticator`).
- **Frontend home page:**
  - It shows sample data (`src/data/mock.ts`).
  - Its "sign out" button only links to `/login` (no logout API until O2).
- **Push instructions:** my earlier ones suggested `git branch -M main`, but the branch is still `master` and has no remote.
- **Live MySQL version:** the live server is 26.7.0, newer than Flyway 12.4's verified versions (it warns "latest verified 9.4"). The migrations passed there, but a Flyway update should cover it.
- **The `mysql:26.7.0` image** (1.31 GB) is still on the Mac, waiting for your service-image decision.
- **`.claude/skills/securedev-test-gate`** still lists the old leak patterns; the O1 gate used the same set, but O2 will need OTP, ticket and recovery-code patterns.
- **No C2 or O status packs yet:** `feature-c2-status.md` and `feature-o-status.md` don't exist (planned after C2 Part 3's and O5's live checks).
