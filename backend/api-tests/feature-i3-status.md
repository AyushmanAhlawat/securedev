# Feature I3 — Project services, dev env values and setup commands

Status: **DONE, no open bugs.** All three parts are built and live-checked. One product gap was found (no
"create file" API, a Feature C gap), worked around with the owner's terminal as agreed, and planned below.
Tests: `mvn clean test`: **326 run, 0 failures, 0 errors, 1 skipped** (262 before I3). The leak scan of the test
log was clean, and every run left the live containers and networks untouched.

## 1. Summary

A MERN project now really runs in its workspace: dev databases/caches as service containers on `localhost`,
dev env values, and one-time setup commands. The project defines them, the owner approves them, and nothing
touches production.

### Part 1: definition and approval (S.1–S.5)

| Item | What |
|---|---|
| S.1 | `ProjectServicesProperties`: approved images **mongo:7, redis:7, mysql:8, postgres:16**, each pinned by digest, with port, non-root user (999:999), data path, tmpfs paths, a 127.0.0.1-only command and an init folder; limits (4 services, 50 env values, 20 setup, 10 run commands), setup timeout 15 min, setup log cap 256 KB, `service-data/` (git-ignored), CPU/memory/process limits, `propose-on-connect`, `prefetch-images` (both off in tests). |
| S.2 | Strict reader of `.securedev/services.yaml` (and the owner's PUT body, same rules): safe YAML (no custom tags, no aliases of collections, no duplicate keys, one document, 64 KB, depth limit); only `services[].name/alias/env/init` + top-level `env/setup/run`; 40 forbidden keys refused with "not allowed in SecureDev" (privileged, volumes, ports, build, network_mode, devices, cap_add, extra_hosts, user, …), anything else "unknown key"; approved images only; one service per port; reserved env names (PATH, LD_PRELOAD, npm/yarn/cargo/mise settings…); Docker socket refused; **secret-looking values refused with a dev-value hint** (AWS/GitHub/GitLab/Slack/Stripe/Google/OpenAI-style keys, JWTs, private keys, Azure keys, passwords in URLs for non-local hosts, long random strings). Problems name keys, never values. Compose importer: approved images + their env; everything else listed as "left out" (names only). |
| S.3 | `project_service_definitions` (one PROPOSED + one CONFIRMED row per project, version, who/when). `GET /api/v1/projects/{id}/services` (owner: everything incl. proposal; members: images, aliases, ports, env NAMES only), `PUT` (owner only, version + 1), `POST …/services/import-compose` (owner only; proposal + left-out report, stores nothing). Audit `PROJECT_SERVICES_CHANGED` with counts only. |
| S.4 | Mirror reader for files in folders (regular files only, never through a link, no `..`). `.securedev/services.yaml` is read after a connect and after every default-branch push → **PROPOSED only**; a refused file shows its problems to the owner; never auto-confirmed. |

### Part 2: running services (S.6–S.10)

| Item | What |
|---|---|
| S.6 | `ServiceContainerSpecFactory`: never root, read-only root, all capabilities dropped, no-new-privileges, CPU/memory/process limits without swap, image only by digest, only the private data folder writable (real path checked; no links out; never app data), optional seed file read-only and only from inside the workspace, network only `container:<workspace container>`. Runtime: pull by digest (server-side), start/list service containers (this instance only). |
| S.7 | Services start right after the workspace container (before the terminal ticket), stop/go with it; service data deleted with the workspace; the reaper removes orphan services of this instance only; confirmed images are pre-pulled in the background. |
| S.8 | Confirmed env values go into the workspace container (after SecureDev's own, never replacing one); a changed definition recreates exactly what changed; a new workspace container also recreates its services. **The workspace container's fingerprint includes the image's content id**: a rebuilt `securedev-base:1` recreates containers on the next open. Container specs never print env values. |
| S.9 | `securedev-base:1` (+ tauri, installer): `psql` 16.16, `mysql` 8.0.46, `redis-cli` 7.0.15 (apt, by package name on the digest-pinned Ubuntu) and `mongosh` 2.14.4 (pinned version + SHA256, verified in a builder stage); installed versions in `/etc/securedev/clients` and the image label `securedev.clients`. Still no git/curl/wget/ssh/sudo, no setuid files. |

### Part 3: setup commands and status (S.11–S.14 + services status)

| Item | What |
|---|---|
| S.11 | `WorkspaceSetupRunner`: the confirmed `setup` runs ONCE per workspace and confirmed version (again only after a new confirmation), in the background (own pool of 2), as `dev` in `/workspace` inside the workspace container (installs go through the I2 gateway), one command after another, stops at the first failure, one overall time limit enforced inside the container (coreutils `timeout`, then kill), log capped at 256 KB on whole characters with "setup command N of M" headers instead of the command text; runs interrupted by a restart are marked FAILED. Table `workspace_setup_runs`. |
| S.12 | `GET /api/v1/workspaces/{id}/setup-log`: the workspace's user and the project owner; everyone else 404; never cached. |
| S.13 | Audit `WORKSPACE_SETUP_COMPLETED` / `WORKSPACE_SETUP_FAILED` with status and duration only. |
| Status | `GET /api/v1/workspaces/{id}/services-status` (the workspace's user): RUNNING, STOPPED, NOT_STARTED or FAILED with a fixed reason (image not downloaded, could not be started, no longer approved, stopped unexpectedly with exit code). Never logs, env values or paths. Each service starts on its own: one failure never stops the others. |

## 2. Results

### Checkpoints
- Checkpoint 1 (Part 1): 301 tests passed.
- Checkpoint 2 (Part 2): 313 passed; images rebuilt and checked offline (4 clients present, every forbidden tool `absent`, 0 setuid files).
- Final (Part 3): **326 passed**.

### Part 2 live check: 10/10 PASS

| # | Check | Account | Result |
|---|---|---|---|
| 1 | Owner confirms mongo:7 + redis:7 (v1); audit counts only | owner | PASS |
| 2 | Member `GET …/services`: names only | member | PASS |
| 3 | Member `PUT …/services` → 403 | member | PASS |
| 4 | Member terminal: container recreated with the new image, services start | member | PASS |
| 5 | `mongosh … ping` → 1 on localhost | member | PASS |
| 6 | `redis-cli -h 127.0.0.1 ping` → PONG | member | PASS |
| 7 | Service lockdown via `docker inspect` (user, network mode, read-only, caps, limits, no ports, instance label, only data writable) | — | PASS |
| 8 | No internet from either service (1.1.1.1, 8.8.8.8, GitHub, npmjs) | — | PASS |
| 9 | Owner workspace cannot reach the member's services (IP and name) | owner | PASS |
| 10 | Owner's own services on its own localhost | owner | PASS |

### Part 3 live check (spendlens, project 2)

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| A0 | Save API on a NEW file | owner | — | 404 "Path not found" (save only overwrites existing files: Feature C gap, see §3) | FINDING |
| A1 | Owner terminal: `mkdir -p .securedev` + heredocs for `frontend/package.json` and `.securedev/services.yaml` | owner | written exactly | 103 + 168 bytes; content identical via the file API | PASS |
| A2 | `GET …/changes` lists both | owner | 2 untracked | both UNTRACKED | PASS |
| A3 | Branch → commit → push → PR | owner | 201/201/200/201 | branch `securedev/AyushmanAhlawat/i3-project-services`, commit `974ea6dc`, **PR #3** | PASS |
| B1 | Merge webhook + mirror + feed; services proposal | owner | PROPOSED, not confirmed | delivery 28 PROCESSED, audit 363 REPOSITORY_MIRROR_REFRESHED, notification 10 MAIN_UPDATED; `proposed` source REPOSITORY with 2 services, env, setup; confirmed still v1 | PASS |
| B2 | Owner `PUT …/services` with the proposal | owner | v2 | v2; proposal gone; audit 364 "v2 confirmed: 2 services, 2 env values, 1 setup commands, 0 run commands" | PASS |
| B3a | Member takes in `main` (Feature K update) | member | fast-forward | FAST_FORWARDED to `8f41389`; `frontend/package.json` with `mongodb ^6.0.0`; `.securedev/` outside the member's folder → 403 | PASS |
| B3b | Member terminal: container recreated (env changed), env present | member | recreated | container `117a3f43` → `76d90e70`; `MONGO_URI`, `REDIS_URL` set | PASS |
| B3c | Setup in the background | member | SUCCEEDED | v2, 1 command, exit 0, 10 s, "added 12 packages in 9s" (via the gateway) | PASS |
| B4a | `node -e` with the mongodb driver and `MONGO_URI` | member | PING 1 | `PING 1`, exit 0 | PASS |
| B4b | `redis-cli -u "$REDIS_URL" ping` | member | PONG | `PONG` | PASS |
| B5 | `GET …/services-status` | member | both RUNNING | v2: mongo RUNNING, redis RUNNING | PASS |
| B6a | Audit | — | v2 + setup completed, counts/status/duration only | 364 v2 confirmed; 371 "ws-712f435f: v2, 1 commands, 10s"; 377 "ws-dcf9754e: v2, 1 commands, 4s" | PASS |
| B6b | Leak scan: env values / setup commands / setup output in the audit log and notifications | — | none | 0 rows for `mongodb://localhost:27017/app`, `redis://localhost:6379`, `npm install`, `cd frontend`, `added 12 packages`, `MONGO_URI`, `REDIS_URL`; 0 notifications (the live app logs only to the console; the test log scan was clean) | PASS |
| B7 | Owner's own workspace: setup ran there too | owner | SUCCEEDED | v2, exit 0, 4 s; its services RUNNING | PASS |
| B8 | Setup log access across users | owner / member | owner reads member's; member not owner's | owner 200 on the member's log; member 404 on the owner's | PASS |

Side observation (not a bug): notification 10 counted 1 changed file for PR #3, because `frontend/package.json` was
already on `main` (a separate push at 15:05); only `.securedev/services.yaml` differed.

## 3. Bugs and findings

| Id | Severity | Status | Description |
|---|---|---|---|
| I3-G1 | Gap (Feature C) | **Open, planned** | No API creates a new file or folder: `PUT …/files/content` only overwrites existing files (404 otherwise), so a member cannot add a file without the terminal. Used the owner's terminal for the live check, as agreed. Planned item before the frontend (see §7). |
| — | — | Fixed during development | `:` in `.properties` keys must be escaped (`approved-images[mongo\:7]`); the new connect listener made a second mirror call (now behind `propose-on-connect`, off in tests); confirming services in a Spring test would pull real images (now behind `prefetch-images`, off in tests); an early refactor left a stray block in the runner (cleaned before any test). |

## 4. Security confirmations

- Repo files only ever PROPOSE; only the owner confirms (members 403, outsiders 404).
- Forbidden container settings (privileged, mounts, ports, network modes, devices, capabilities, root, the Docker
  socket, unknown keys) are refused by the reader AND by the spec factory (17 refused cases tested).
- Env values: never logged, never audited, never shown to members (names only); secret-looking values refused.
- Services: non-root, read-only root, no capabilities, no-new-privileges, limits, digest-pinned images pulled by the
  server, listening on 127.0.0.1 only, in the workspace's network namespace: no internet, not reachable from other
  workspaces (verified live and in real-Docker tests).
- Service data is private per workspace (`service-data/<workspaceId>/<alias>`), deleted with the workspace, links
  never followed.
- Setup runs as `dev` in the locked workspace container, time-limited inside the container, log capped and readable
  only by the workspace's user and the project owner; status/duration-only audit.
- Workspace images still have no git/curl/wget/ssh/sudo and no setuid files.

## 5. Cleanup

- **GitHub (spendlens):** PR #3 merged; branch `securedev/AyushmanAhlawat/i3-project-services` (can be deleted);
  `main` now has `.securedev/services.yaml` and `frontend/package.json` (mongodb ^6.0.0).
- **Project 2:** services v2 confirmed (mongo:7, redis:7, 2 env values, 1 setup command); setup ran in both
  workspaces.
- **Running:** 2 workspace containers + 4 service containers (stop after 30 min idle).
- **Disk:** `backend/service-data/` (git-ignored), about 300 MB of mongo files per workspace; `frontend/node_modules`
  in both workspaces (hidden, never committed).
- **Docker images:** `mongo` (1.14 GB) and `redis` (192 MB) pulled by digest (untagged); rebuilt
  `securedev-base:1` (1.89 GB), `securedev-base-tauri:1` (2.82 GB), `securedev-installer:1` (1.89 GB).

## 6. Project status

| Feature | What | Status |
|---|---|---|
| A–H | Sign-in, projects, workspaces, App tokens, performance, branches/PRs, webhooks, anti-leak | done |
| I | Browser terminal, hardened containers, toolchains, build files | done |
| I2 | Package installs without internet | done |
| **I3** | **Project services, dev env values, setup commands** | **done (gap I3-G1 planned)** |
| I4 | App preview | pending |
| J | Server hardening | pending |
| K | Update from main, notifications, announcements, safe saves | done |
| T | Pre-push test gate | pending |

## 7. Follow-ups

**Planned before the frontend:**
- **Create file / create folder API (Feature C gap, I3-G1):** same path, member-folder, build-file and hidden-path
  rules as save; audit; tests.

**For J:**
- mysql:8 and postgres:16 have no real-Docker test yet; both need a password env value (`MYSQL_ROOT_PASSWORD` /
  `POSTGRES_PASSWORD`, a dev value) in the owner's definition, or they do not start.
- Postgres checks the ownership of its data folder; this may fail with bind mounts on Docker Desktop.
- On Linux, service data folders must belong to uid 999 (Docker Desktop on the Mac does not need this).
- Service data size: about 300 MB of mongo files per workspace on a fresh start; needs a size limit / cleanup policy.
- Base image size 1.89 GB (tauri 2.82 GB) after the DB clients (mongosh bundles its own Node runtime).
- mongosh: today version + SHA256 (trust on first use); add a signature check against MongoDB's key.
- Service failure reasons are kept in memory: after a restart a failed service shows NOT_STARTED until the next
  terminal open.
- A FAILED or TIMED_OUT setup re-runs only after the owner confirms a new version; a "run setup again" action for
  the member/owner may be wanted.
- Carried over: `securedev.instance.adopt-unlabelled=true` (turn off once no unlabelled objects remain), invites
  while a project is disabled, and the I2 items (storage ownership on Linux, address pools, proxy cache policy).
