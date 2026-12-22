# SecureDev — feature status (2026-12-22)

Sources: `CLAUDE.md`, `docs/project-notes.md`, `backend/api-tests/feature-*-status.md` (F, G, H, I, I2, I3, I4, K), the code
(24 controllers, `db/migration` V1–V3, `company` package) and the last full test run (O1 work in progress, commit
`b7a27cc`). The suite was not re-run for this report.

## 1. Features

| Feature | What it does | Status | Evidence | Open bugs / gaps | Why still open | Next step |
|---|---|---|---|---|---|---|
| Base | Spring Boot 4.1 / Java 21 backend, error format, security config, Docker images | Done | Built before status files; covered by tests; re-checked in O5's live check. `config/`, `docker/` (6 images), `GlobalApiExceptionHandler`; context-load test passes | CSRF decision | Waiting for a decision (O2 turns CSRF on) | O2 |
| A | Sign-in with GitHub OAuth, session | Done | Built before status files; covered by tests; re-checked in O5's live check. `GithubController` (`/github/connect`, `/callback`). Since O1, sign-in no longer creates accounts (403 if none is linked) | — | O2 removes GitHub login (by design) | Replaced in O2 |
| B | Projects, members, shared folders | Done | Built before status files; covered by tests; re-checked in O5's live check. `SharedProjectController`, `ProjectMemberController`, `ProjectSharingApiTest` | A/B Postman collection (F follow-up) | Planned order (not needed until T) | O3 replaces owner checks with permissions |
| C | Workspaces, file explorer, read and save | Done | Built before status files; covered by tests; re-checked in O5's live check. `WorkspaceController`, `WorkspaceFileController`, `WorkspaceFileContentController` | O1 failing tests (deletion, preparation) | Blocked by the O1 test fixes | Fix the O1 tests |
| D | GitHub App installation tokens (never stored) | Done | Built before status files; covered by tests; re-checked in O5's live check. `githubapp/` (JWT signer, token provider) | — | — | O4 (per-company installation) |
| E | Performance: mirrors, bounded workers, virtual threads | Done | Built before status files; covered by tests; re-checked in O5's live check. `RepositoryMirrorServiceImpl`, async executors | — | — | — |
| F | Branches, commits, push, pull requests | Done | `feature-f-status.md`; F-B1 fixed; F-FU1 closed in K | F-FU2 (member push/commit live check), error-body decision | Waiting for a live check and a decision | Run F-FU2 in the O5 live check |
| G | GitHub webhooks (signed, de-duplicated) | Done | `feature-g-status.md`, `GithubWebhookController`; G-O2 fixed in K | G-O4 (`failure_reason` naming), G-FU1 (live check) | G-O4 waited for Flyway (now in place); G-FU1 is planned order | O4 (company from the installation); rename in a migration if wanted |
| H | Anti-leak: read limits, bulk-read detection, security events | Done | `feature-h-status.md` (56/56 live, 106 tests then) | H-O1 (8 orphan workspace folders), H-O2 (limits in memory → J), H-O3 (listings/diffs not counted) | H-O1 waiting for cleanup approval; H-O2 is J; H-O3 waiting for a decision | Cleanup approval; J |
| I | Browser terminal, hardened containers, mise toolchains, build files | Done (O1 broke tests) | `feature-i-status.md` (I3-B1/B2 fixed); `TerminalSessionController` | O1 failing tests (terminal, container service, spec factory, toolchain); I2-O4 (slow terminal under a fork bomb) | Blocked by the O1 test fixes | Fix the O1 tests |
| K | Update from main, notifications, announcements, If-Match saves | Done (O1 broke tests) | `feature-k-status.md` (K-B1/B2 fixed); `WorkspaceSyncController`, notification controllers | O1 failing tests (notification feed); pending updates in memory (J); 90-day cleanup (J) | Blocked by the O1 test fixes; the rest is J | Fix the O1 tests |
| I2 | Packages without internet: gateway, npm cache, crates | Done (O1 broke tests) | `feature-i2-status.md` (I2-B1–B3 fixed); `PackageRequestController` | O1 failing tests (package request log) | Blocked by the O1 test fixes | Fix the O1 tests |
| I3 | Project services, dev env values, setup commands | Done (O1 broke tests) | `feature-i3-status.md`; `ProjectServicesController`, `WorkspaceServicesController` | O1 failing tests (workspace services, cleanup transaction) | Blocked by the O1 test fixes | Fix the O1 tests |
| I4 | App preview on its own origin, gateway, HMR | Done (O1 broke tests) | `feature-i4-status.md` (17/17 live); preview controllers | O1 failing test (`PreviewDockerTest`) | Blocked by the O1 test fixes | Fix the O1 tests |
| C2 Part 1 | Create file / folder | Done | Checkpoint 1 accepted; `POST …/files/content`, `POST …/files/folders` | No `feature-c2-status.md` yet (by plan, after the live check) | Planned order (status pack after Part 3's live check) | — |
| C2 Part 2 | Run setup again; stored service failure reasons; write limit | Done (O1 broke a test) | Checkpoint 2; `POST …/setup-runs`; V2 adds `workspace_service_failures` | O1 failing test (`WorkspaceSetupRerunApiTest`) | Blocked by the O1 test fixes | Fix the O1 tests |
| C2 security fix | File helper in the container (openat2), pause around host git, B4, G4 | Done | Checkpoint 3 approved; race probe tests | C2-G5 (amd64 openat2 not verified) | Depends on the VPS (x86_64, Linux 5.6+) | Verify on the VPS |
| C2 Part 3 | Rename and delete on the helper (+ 2 fixes: file ops count as activity; setup/preview wait for a pause) | Paused | Not started; the 2 fixes are not started either | C2 leftovers (listed under J in project-notes) | Paused for O | After O5 |
| O1 | Flyway, companies, tenant scoping, company folders, Docker labels | Partial | V1–V3 (baseline path tested on MySQL 8), `company/`, `TenantRepositoryRulesTest`, `WorkspaceFolderMigrationImplTest`; local commit | **38 failing tests**; no checkpoint; not yet restarted on the live database; scratch MySQL container still running | In progress | Fix the tests → gate → Checkpoint O1 |
| O2 | Sign-up, email OTP, TOTP, password sign-in, sessions, CSRF | Not started | No auth endpoints; no Mail/Argon2 dependencies yet | — | Depends on O1 | After Checkpoint O1 |
| O3 | Roles, permissions, invites | Not started | — | — | Depends on O2 (accounts) | — |
| O4 | GitHub installation per company; link a GitHub account | Not started | — | — | Depends on O2/O3 | — |
| O5 | Two-company isolation tests + live check | Not started | Only the repository rule test exists so far | — | Depends on O1–O4 | — |
| T | Pre-push test gate | Not started | — | — | Planned order (after the frontend) | — |
| J | Hardening (TLS, Redis, rootless Docker, Linux ownership, logging, limits…) | Not started | ~17 items listed in project-notes | See "Blocking go-live" | Planned order (before VPS) | — |
| DB audit | Review of keys, FKs, indexes and delete rules | Partial | FK/delete rules done in O1 V3; EXPLAIN index review moves to J (after O) | EXPLAIN index review | Planned order (J, after O) | J |
| Frontend | React/Vite UI | Not started | React 19 + Vite + Tailwind v4 templates built outside this repo; imported in Part 3 of this prompt (`frontend/` is the Vite starter until then) | CSRF and polling rules noted | Planned order (after O) | — |
| VPS deployment | Production hosting | Not started | — | See "Blocking go-live" | Blocked by O, T, J, C2-G5 | — |
| Git/backup | Version control and data backups | Partial | Local git, commit `b7a27cc`, no remote; no `backend/backups/` yet | No DB or folder backup taken; no remote | Waiting for Ayushman (push and backups are his to run) | Push to a private repo; back up before the O1 restart |

## 2. Open bugs and gaps

- **O1 failing tests (38):** list in section 5; tracked in this report and at Checkpoint O1.
- **O1 leftovers:**
  - The scratch container `securedev-o1-mysql-check` is still running; it is removed at Checkpoint O1.
  - The live MySQL reports 26.7.0, but the migrations were tested on mysql:8.
- **C2-G5:** amd64 openat2 is unverified (Docker Desktop emulation has none). Tracked in project-notes, J.
- **C2 Part 3 + the 2 pre-Part-3 fixes:** paused. Tracked in project-notes, J (C2 leftovers).
- **G-O4:** naming of `failure_reason`. Tracked in `feature-g-status.md`.
- **G-FU1, F-FU2:** leftover live checks. Tracked in `feature-k-status.md` §7 and project-notes.
- **H-O1:** 8 orphan workspace folders. **H-O2:** limits are in memory. **H-O3:** listings and diffs are not counted. Tracked in `feature-h-status.md`.
- **I2-O4:** a new terminal is slow under a fork bomb. Tracked in `feature-i-status.md`.
- **CSRF decision:** tracked in project-notes; planned for O2.
- **A/B Postman collection; error-body decision:** tracked in `feature-f/g-status.md`.

## 3. Blocking go-live (before VPS deployment)

1. **Feature O:** O1–O5 complete, including the O5 two-company isolation tests (every endpoint across companies → 404; separate containers, folders and labels).
2. **CSRF on and the CORS origin set** (O2).
3. **C2-G5:** helper verified on the real x86_64 VPS (Linux 5.6+).
4. **C2 Part 3,** plus the two pause/activity fixes.
5. **T** (pre-push test gate) and the **frontend**.
6. **J — production setup:**
   - previews on a separate registrable domain, with wildcard TLS and a Secure `__Host-` cookie;
   - in-memory state moved to Redis or another shared store (H-O2, tickets, previews, pending updates);
   - rootless Docker with a uid-mapping check, a seccomp/AppArmor review and Docker address pools;
   - Linux ownership (uid 1000 for host git writes; 101/999/10001 elsewhere).
7. **J — limits, logging and clean-up:**
   - size limits and clean-up (service data, proxies, 90-day notifications);
   - mise downloads through the proxy (I-O4), and the mongosh signature;
   - a logging review (no secrets, generated-password line, cap on rejected-webhook audit rows);
   - `adopt-unlabelled=false`;
   - per-user limits across workspaces.
8. **Backups:**
   - a scheduled DB dump plus a copy of the `data/` folders, with a tested restore;
   - a pushed private repo;
   - a backup taken before the O1 restart on the live database.

## 4. Order of remaining work

O1 → O2 → O3 → O4 → O5 → C2 Part 3 → Frontend → T → J → VPS

- **O1 → O2:** accounts, sign-in and sessions need companies and tenant-scoped data first, and O1 must be green before the live restart.
- **O2 → O3:** roles and invites belong to real accounts. An invite ends with setting a password and TOTP enrolment, which O2 builds.
- **O3 → O4:** starting the GitHub install needs the `github.manage` permission, and the installation is bound to company + user.
- **O4 → O5:** the isolation tests need every company-owned thing in place, including per-company installations and webhooks.
- **O5 → C2 Part 3:** C2 was paused for O. Rename and delete then reuse the company-scoped paths and audits.
- **C2 Part 3 → Frontend:** the UI needs the finished file API (create, rename, delete) and the final sign-in flow.
- **Frontend → T:** the pre-push gate covers both backend and frontend checks.
- **T → J:** hardening changes run under the gate, so no regressions slip in.
- **J → VPS:** the go-live blockers (TLS, separate preview domain, shared state, rootless Docker, C2-G5) are J items.

## 5. Tests

**Latest full run** (O1 in progress, before the folder migration test and the baseline test were added):

| Run | Failures | Errors | Skipped |
|---|---|---|---|
| 409 | 22 | 16 | 2 |

- **Skipped:** the MySQL variant of `SchemaMigrationTest`, and `LiveWorkspaceContainerCheckTest`.
- **Added since, run on their own, all pass:**
  - `WorkspaceFolderMigrationImplTest` (3);
  - `LiveBaselineMigrationMysqlTest` (1, scratch MySQL only).

**Failing tests by feature** (38 in total; all are fallout from the O1 changes, not new behaviour):

| Feature | Test class (failing) | Count |
|---|---|---|
| I | `TerminalWebSocketApiTest` 8, `WorkspaceContainerServiceImplTest` 8, `TerminalWebSocketDockerTest` 2, `WorkspaceContainerSpecFactoryImplTest` 1, `ProjectToolchainApiTest` 1 | 20 |
| I3 | `WorkspaceServicesTest` 3, `TerminalCleanupTransactionTest` 1 | 4 |
| C / E | `WorkspacePreparationApiTest` 3, `WorkspaceDeletionServiceImplTest` 1 | 4 |
| H | `WorkspaceGitStoreMigrationImplTest` 3 | 3 |
| I2 | `PackageRequestLogApiTest` 2, `PackageRequestEndToEndDockerTest` 1 | 3 |
| K | `NotificationFeedApiTest` 2 | 2 |
| I4 | `PreviewDockerTest` 1 (class-level error) | 1 |
| C2 Part 2 | `WorkspaceSetupRerunApiTest` 1 | 1 |
