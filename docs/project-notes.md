# SecureDev — project notes

Compact memory of decisions and state. Full details live in `backend/api-tests/feature-<x>-status.md`.
No history, logs or test output here. Keep under ~150 lines.

## Architecture decisions (current)
- Backend: Spring Boot 4.1 / Java 21 / Maven, package `com.securedev.backend`, MySQL `secureDev` (Hibernate
  schema by Flyway since O1, Hibernate `ddl-auto=validate`), H2 in tests (Flyway migrations). Virtual threads on.
- Sign-in (O2): company short name + email + password (Argon2id) → authenticator code (TOTP, secret AES-GCM with
  SECUREDEV_TOTP_KEY) or a backup (email code, recovery code) → server-side session `SDSESSION` (row per browser,
  idle 8 h, absolute 7 d, checked every request); CSRF on (XSRF-TOKEN cookie → X-XSRF-TOKEN); CORS frontend origin only.
  Legacy GitHub sign-in stays for pre-O accounts until O3; repo access through the GitHub App (installation
  tokens, never stored); GitHub is only called by the server.
- Onboarding gate (O4 Step A): a company sees project data only after it linked a GitHub App installation
  (`github_installations`, one company per installation id) and has ≥1 project. `GET /api/v1/me` gives
  `onboarding.nextStep`; `OnboardingGate` answers 403 ONBOARDING_INCOMPLETE on project/workspace/notification/activity
  routes; the frontend's one `SignedInGate` redirects every signed-in URL. Connect GitHub = option A of
  `docs/github-connect-analysis.md`: authorize the App first, user token only in server memory (≤15 min, per sign-in
  session), the page polls the installations, the owner picks one (personal account they own or an org they own,
  O4-G1), re-checked, linked, token discarded. Webhooks find their company via the installation and never link.
- Roles and permissions (O3): built-in OWNER (all + owners-only), ADMIN (all permissions), DEVELOPER
  (project.code.write), VIEWER (read-only) in code (`access.BuiltInRoles`); custom roles = name + permissions from the
  fixed list (`access.Permission`) in `company_roles`. One `PermissionService`: company permissions from the role,
  project permissions also need membership (or projects.manage); the project OWNER (who connected it) holds every
  project permission there. Read-only = `ProjectAccessGrant.canWriteCode` false, checked at every code write. Rules:
  no escalation, only owners manage owners, ≥1 owner. Invites: `/api/v1/invites` (token hash, 7 days, once; token
  only in bodies/email, never in a server URL); accept → authenticator enrolment (same as sign-up).
- Local setup: `docs/local-setup.md`; settings templates `backend/.env.example` (a test checks every `${VAR}` is
  listed and no value looks like a secret) and `frontend/.env.example` (VITE_* is public; lint refuses secret-like
  names). Browser-only checks are collected in `docs/manual-checks.md`.
- GitHub App settings that matter: the App must be **public** for other accounts to install it (GitHub shows 404
  otherwise; App settings → Advanced → Make public); organization permission **Members: read-only** is required
  for the org-owner check (O4-G1); user authorization during installation OFF; Setup URL = the frontend's
  `/onboarding/github/done?result=installed` with "Redirect on update".
- Builds: the test gate and every Claude build use `-Dsecuredev.build.dir=target-gate`; `target/` belongs to the
  running dev backend.
- One bare mirror per project; each workspace is a work tree WITHOUT `.git` (git data in a separate store); folder
  members get a sparse checkout of their shared folder; root build files are read-only for folder members.
- All file paths go through `WorkspacePathResolver` (no escape, hidden `.git`/`node_modules`, member scope, no
  `./..` segments) — checks only, no disk. Since C2 every list/read/save/create runs INSIDE the workspace container as
  `dev` through the image's file helper (`openat2` RESOLVE_BENEATH; writes never through a link → 400 "This path goes
  through a link; edit it in the terminal"; reads follow links inside /workspace and the resolved path is re-checked).
  A stopped container is started first; one on an older image is recreated first (terminals closed: "SecureDev was
  updated — reopen the terminal"). First run per server: helper self-test (openat2/renameat2); unsupported → every
  file operation 503 "kernel too old" + one ERROR log; image without the helper (126/127) → fixed 503. Every
  save/create waits on the workspace git lock.
- Host git on a work tree (status, diff, commit, discard, update, sparse/build-file sync, branch) runs while the
  workspace container is paused (`WorkspaceWorkTreeGuard`, lstat check of the folders, unpause in finally, start-up
  recovery); container start, shell open and helper runs take the same per-workspace lock.
- Workspace containers: one per workspace, non-root `dev` (1000), read-only root, cap-drop ALL, limits, no git/curl;
  the only network is the workspace's internal network (package gateway; preview gateway only while a preview is
  open). Spec fingerprint includes the image content ID.
- Every Docker object carries `managed-by=securedev` + `securedev.instance=<id>` (`local` in the app,
  `test-<uuid>` in tests; scheduling off in tests).
- Audit: counts, sizes, statuses and durations; file-operation audits (save/create/rename/delete/discard/access denied) may add
  the workspace-relative path; never content, commands, env values, headers, cookies or tokens.
- In-memory state (per server instance): read/write limits, terminal tickets, preview state, rerun cooldown,
  pending default-branch updates (→ Redis/shared store in J).
- Errors: `ResponseStatusException` → `GlobalApiExceptionHandler`, fixed safe messages; it now passes exception
  headers (e.g. `Retry-After` from `TooManyRequestsException`).

## Features
- **A** Sign-in (GitHub OAuth) — done.
- **B** Projects, members, shared folders — done.
- **C** Workspaces + file explorer/read/save — done (create/rename/delete → C2).
- **D** GitHub App installation tokens — done.
- **E** Performance: mirrors, bounded workers, virtual threads — done.
- **F** Branches, commits, push, PRs — done (status: feature-f-status.md).
- **G** GitHub webhooks (signed, deduplicated) — done (feature-g-status.md).
- **H** Anti-leak: read limits, bulk-read detection, security events — done (feature-h-status.md).
- **I** Browser terminal (one-time tickets, hardened containers, mise toolchains, build files) — done.
- **K** Update from main, notifications, announcements, If-Match safe saves — done.
- **I2** Packages without internet: nginx package gateway + Verdaccio npm cache, crates cache — done.
- **I3** Project services (mongo/redis/mysql/postgres, digest-pinned), dev env values, setup commands — done.
- **I4** App preview: own origin `<id>.preview.localhost:8081`, ticket → host-only cookie, locked nginx preview
  gateway (key + edge net + exact targets), HMR WebSockets; per-project switch, off by default — done.
- **C2** Create/rename/delete files and folders + "run setup again" — in progress:
  - Part 1 done (checkpoint passed): `POST …/files/content?path=` (201 + ETag), `POST …/files/folders?path=`;
    shared path checks (`./..` now 400 for read/save too); 5 MB text limit shared with save.
  - Part 2 reported at Checkpoint 2: `POST …/workspaces/{id}/setup-runs` (own user; 409 nothing to
    run / running; 1 per 60 s, 10 per hour, 429 + Retry-After; attempt number in the log; audit
    `WORKSPACE_SETUP_RERUN_REQUESTED`); service failure reasons stored (`workspace_service_failures`);
    per-user write limit 20/s, burst 100 (save + create).
  - Security fix (C2-B1/B2/B3 host check-then-write race, G3 host git, B4, G4) built: file helper in the image,
    pause around host git. Checkpoint 3 approved.
  - Part 3 on `feature/files-rename-delete`: fixes first — file operations are workspace activity (at most every
    30 s), setup and preview-probe execs wait for a git pause (`runWhenNotPaused`; a pause that slips in is retried,
    bounded) and are never FAILED by one. Then `POST …/files/rename?from=&to=` and `DELETE …/files?path=&recursive=`
    on helper v3 (`rename`: renameat2 NOREPLACE, no link anywhere; `delete`: directory handles, links removed never
    followed, max 100,000 entries, nothing removed above it); never the workspace folder, a member's shared folder
    itself or root build files for members; `project.code.write`; write limit; audits WORKSPACE_FILE_RENAMED /
    WORKSPACE_FILE_DELETED via AuditedPaths; race probes for both. Checkpoint pending; browser checks in
    `docs/manual-checks.md`.
  - I-B1 (found by the gate): the toolchains answer could say `toolchainReady: true` next to a tool still shown
    INSTALLING (state and readiness read separately); now one install lookup per tool gives both.
- **O** Accounts, companies, roles (O1–O5) — built and isolation-tested; details and test map in
  `backend/api-tests/feature-o-status.md`. Open: re-invite DM Infotech, then remove the legacy GitHub sign-in; the
  O2 browser checks (`docs/manual-checks.md`).
- **Frontend Part 3** React 19 + Vite + Tailwind v4 import, API module, auth pages on the O2 contract — done (`d0bfe15`).
- **Home (Part B)** Role-aware Home on `feature/home-dashboard`: `GET /api/v1/home` (projects, resume, updates,
  activity mine/team, admin summary; server-filtered), alerts (V8 `user_alerts`, 16 types made from audit events via
  `AuditAlertRouter` + direct hooks; `/api/v1/me/alerts`, 90-day cleanup), announcement categories
  (BREAKING/RELEASE/NOTICE), header bell (60 s poll while visible) and `/alerts`; Home-G2: updates follow the
  projects Home shows (`projects.manage` → every company project) — merged (PR #2).
- **Settings + project page** on `feature/settings-projects`: `/settings/profile` (name, password with other sessions
  ended, sessions, GitHub identity link — identity only, unique per company, own signed state — and unlink (current
  authenticator code, audited, alert to the member), recovery codes with a current code), `/settings/company` (company.settings.manage; slug read-only), `/settings/github` (github.manage:
  installations, live repositories, Check again reconciles project access like the webhooks, Reconnect), project page
  `/projects/:id` (`GET /api/v1/projects/{id}/overview` returns the project permissions; sections follow the server's
  rules). O3-B2: legacy GitHub sign-in refuses accounts with a password. Project alerts open `/projects/:id`; setup
  and service failures and default-branch updates open the workspace. Home-G1 done. — checkpoint pending.
- **Workspace UI** on `feature/workspace-ui` (W1–W4): W1 built — `/workspace/:projectId` (overview → open/poll
  workspace), lazy explorer, tabs, Monaco 0.58 bundled locally (workers via `?worker`, own chunk, no CDN), save with
  the opened version (409 → both versions, keep mine / take theirs), new/rename/delete, Ctrl/Cmd+S/P, read-only
  mode, copy limit + watermark + no drag-out (content in memory only). W1 approved (`91ccda0`).
  W2 built: bottom panel with up to 3 xterm.js terminals (6.0, bundled locally; ticket → same-origin WebSocket,
  binary keystrokes, resize frame, server close reason shown, reconnect = new ticket; copy limit + watermark on the
  terminal), services status (refresh on request), setup log (followed while RUNNING) and "Run setup again";
  terminals and setup runs only with `project.code.write`. Vite dev proxy forwards the WebSocket (`ws: true`).
  W2 committed (`d571df8`). W3 built: sidebar Files | Changes; changes list (read on open, after actions, on window
  focus — never on a timer); Monaco side-by-side comparison, the committed version rebuilt in the browser from the
  unified diff + the current file (new: empty; deleted: from the diff; binary/truncated: shown as text); discard,
  commit (selected or all), new branch, push, pull request (link); "main was updated → Update now" banner with
  "commit first" and conflict-list answers. No backend change. W3 committed (`d436582`).
  W4 built: Preview tab (writers; only when the project has preview on): listening ports and a typed port open a new
  tab that receives the one-time preview address directly (never shown, stored or logged), states OPEN /
  NOT_LISTENING / LOCALHOST_ONLY with the server's hint, open again, close; Packages tab (audit.view) with this
  workspace's downloads (the project log, filtered in the browser).
- **dompurify override:** `frontend/package.json` `overrides` pins dompurify ^3.5.1 because Monaco 0.58 pins a
  vulnerable 3.4.17; drop the override once a Monaco release depends on a fixed dompurify (check `npm ls dompurify`).
- **Workspace polish + O5** on `feature/workspace-polish-o5`. Step 2 built: W-B1 (Changes empty after "save": no
  save ever reached the server — no FILE_SAVED since 21 Dec, work tree unchanged since checkout — while the server's
  save → git status path and the editor's Cmd/Ctrl+S → PUT both work (real-Docker and real-Monaco tests); the UI gave
  no save confirmation or failure state; fixed by autosave + a "Saving…/Saved/Not saved — Retry" indicator; live
  re-check pending, session file expired). Autosave on by default (1.5 s after typing, one save in flight per file,
  409 → conflict dialog, per-user switch stored server-side, V9 `user_editor_settings`); saved view state per member +
  workspace (V9 `workspace_view_states`: tab paths, active tab, cursor/scroll, panels; scope-filtered on read, never
  content); blocked cut never reaches the editor. Step 2 committed (`aadd650`).
  Step 3 built: project page "Anti-leak" tab (replaces the separate App preview tab, which it contains): copy limit
  (0 = blocked), watermark, bulk-read detection on/off + threshold (V10, per project; the read limiter counts distinct
  files per user and project), app preview; always-on items (no downloads, files stay on the server, git isolation,
  server read limits, audit logging) and coming-later items (blur on focus loss, screenshot detection — W5) come from
  the server as keys. Edit: project.settings.manage (preview: project.preview.manage). Audit lists only changed
  settings (old -> new); members get an ANTI_LEAK_SETTINGS_CHANGED / PREVIEW_ENABLED / PREVIEW_DISABLED alert linking
  to the tab; the workspace re-reads its policy on window focus. Live-baseline schema input now lives in
  `backend/.local-test-data/` (git-ignored; see docs/local-setup.md).
  Step 4 (O5) built: isolation tests in `isolation/` (endpoint matrix generated from the controllers, separation of
  folders/Docker/webhooks/tickets, enumeration, A–K/I–I4/C2 flows under the company sign-in); O5-B1 and O5-B2 fixed
  (see feature-o-status.md).
- **fix/browser-session**: BS-B2 — branch/commit/push/pull request/update-from-main need a linked GitHub identity
  (password accounts have none: 409 "Link your GitHub account first", Changes panel and update banner show the hint
  with a link to Profile); BS-B1 — the server's watermark text uses the account's name when there is no GitHub login.
  Browser session checklist: `docs/browser-session.md` (paused; DM Infotech re-invites and legacy sign-in removal wait
  for it).
- **T** Pre-push test gate — built on `feature/t-test-gate` (with fix/browser-session's BS-B1/BS-B2): test definition
  (services.yaml `test:` / build-file detection, confirmed with project.settings.manage, V11), gate OFF/WARN/REQUIRED,
  runs in the workspace container (live log, limits), push/PR need a PASSED run on the exact clean commit,
  `project.tests.bypass` with an audited reason. T-G1 built: Temurin 17/21 + Maven 3.9 from a pinned mise lock
  (checksums per platform, locked install), Maven Central through the gateway (`/maven2/`), JAVA_HOME/MVNW_REPOURL;
  T-G2 (Gradle) open. Details: `backend/api-tests/feature-t-status.md`.
- **J** Hardening — pending (list below).
- Then: frontend, then VPS deployment.

## Open gaps / decisions
- **No VPS deployment until C2-B1/B2/B3 and G3 are fixed and verified.**
- **CSRF:** session-cookie POST/PUT/DELETE routes need a decision before the UI ships.
- **Flyway:** in place since O1 (V1 baseline of the live schema, V2 catch-up, V3 companies, V4 accounts, V5 installations,
  V6 roles/invites, V7 G-O4 rename, V8 alerts, V9 editor settings/view state, V10 bulk-read settings, V11 test gate).
- **UI enforcement of H:** copy-line limit, watermark, event reporting are browser-side. `copyLineLimit` = the most
  lines copied at once, **0 = copying blocked** (H's policy definition; the workspace UI follows it).
- **Project invites while a project is disabled:** decide whether that is wanted (I2).
- **F/G leftovers:** member push/commit checks F-FU2, G-FU1; A/B Postman collection not created.
- **I4 notes:** Vite needs `--host 0.0.0.0` (ignores `HOST`); 30 s ticket must be opened at once.
- **Frontend rule (C2):** do not poll the changes list frequently (it pauses the container); refresh on actions and
  on focus.
- **C2 link rule:** a write through a symlinked folder (or onto a link) inside /workspace is a 400 "This path goes
  through a link; edit it in the terminal"; reads still follow links that stay inside /workspace.

## J (hardening) — one line each
- W1-G1: server-side file index for quick open (Ctrl/Cmd+P), scoped to the member's folders; today it searches only
  the folders opened in the explorer.
- Alerts/bell push via SSE or WebSocket instead of the 60 s poll.
- Production previews on a separate registrable domain; refuse to start if the preview suffix is under the API domain.
- Wildcard TLS for previews (`https`, Secure `__Host-` cookie); listener behind the TLS proxy.
- In-memory state → Redis/shared store (limits, tickets, previews, cooldowns, pending updates).
- Per-workspace preview gateway option (instead of one shared gateway).
- Rootless Docker on the VPS with a uid-mapping check; seccomp/AppArmor review; optional gVisor.
- Linux ownership: package storage uid 101/10001, service data uid 999, preview gateway config uid 101; work-tree
  files written by host git still need uid 1000 (the file API already writes as dev inside the container).
- Docker address pools (one network per workspace).
- Proxy and service-data size limits / cleanup (~300 MB mongo per workspace); package request retention edge case.
- mise installer downloads still go direct (I-O4); mongosh signature check (today version + SHA256).
- mysql:8 / postgres:16 real-Docker tests + password env; postgres data-folder ownership.
- `mysql:26.7.0` (by digest, same version as the live server) is kept as the migration test image for
  `SchemaMigrationTest` / `LiveBaselineMigrationMysqlTest`; it is NOT an approved project-service image.
- Base image size (1.89 GB; tauri 2.82 GB).
- `adopt-unlabelled=true` → turn off once no unlabelled objects remain.
- Logging review: generated-password startup line, cap `GITHUB_WEBHOOK_REJECTED` audit rows, confirm no secrets in logs.
- 90-day notification cleanup; duplicate-notification race log noise.
- Preview: source-exposure limits, filter tool-internal ports, WebSocket counts in audit, preview for owner/shared links (if wanted).
- Per-user limits across workspaces (containers, setups, previews).
- Verify the helper on the real x86_64 VPS (openat2 needs Linux 5.6+) before go-live; amd64 emulation on the Mac lacks
  openat2 (there every file operation answers 503, by design).
- C2 leftovers: the backend needs Docker at start-up (helper image check); reads are capped at 5 MB.
- O3-G1: changing a project member's folder in place while they have a workspace (today 409: remove and add again,
  which deletes their workspace); needs sparse-checkout change that protects uncommitted work.
- O3-G2: hand a project over to another owner (a member who connected a project cannot be removed until then).
- O3-G3: `projects.manage` admins may change project settings without joining (today: access yes, settings need
  membership).
- Network-dependent tests: the package-gateway Docker tests (tag `network`) need npm and crates.io and can fail when
  the internet is slow; the gate runs them apart (`-Dgroups=network`) and reports them on their own line. Later: a
  local registry mirror for tests so they need no internet.
