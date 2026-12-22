# Feature I2 — Package installs without internet

Status: **DONE**. The 3 bugs found in the final live check (I2-B1, I2-B2, I2-B3) are fixed with tests, and
the failed live step was re-run and passes. No open bugs.
Tests: `mvn clean test`: **262 run, 0 failures, 0 errors, 1 skipped** (224 at the end of K). The leak scan of
the test log was clean, and the run left every live container and network untouched (IDs, names, creation
times and states compared before and after).

## 1. Summary

Workspace containers still have no internet. `npm`, `pnpm`, `yarn` and `cargo` work through one SecureDev
package gateway that allows downloads only.

| Part | Content |
|---|---|
| P.1 | `securedev-package-gateway:1` (nginx 1.30.6, uid 101, 90 MB) and `securedev-npm-proxy:1` (Verdaccio 6.11.5, uid 10001, 347 MB); both bases pinned by digest. Gateway: GET/HEAD only (else 405), rate limit per source (50 r/s, burst 300, 128 connections; 429), JSON access log, `/npm/` → Verdaccio, `/crates/` → its own crates.io cache (index config served by the gateway; no `api`). Verdaccio: no publish, unpublish or sign-up, no web UI, no audit. |
| P.2 | `PackageProxyProperties` (`securedev.packages.*`); storage `backend/package-store/` (git-ignored). |
| P.3 | Runtime: managed networks (create, connect, disconnect, remove, list), hardened service containers, health, log-reopen signal. |
| P.4 | `PackageProxyService`: networks `securedev-egress` and `securedev-packages-backend`, then Verdaccio and the gateway, health wait, restart if unhealthy; audit `PACKAGE_PROXY_STARTED` / `PACKAGE_PROXY_UNHEALTHY`. |
| P.6 | Workspace container on its OWN network `securedev-<workspaceId>` (the factory refuses any other); npm/pnpm/yarn/corepack → `http://packages/npm/`, no update/fund/audit calls, fast-fail retries; Cargo `config.toml` (source replacement `sparse+http://packages/crates/index/`) written into the private `CARGO_HOME` before start, links never followed. |
| P.7 | Network created (internal) + gateway joins as `packages` before start; removed on delete/disable; the reaper removes orphan workspace networks only. |
| P.8 | `node_modules/` in every store's git exclude (new clones + existing stores at startup). |
| P.9 | `node_modules` hidden (404, any case) in the file API and explorer; never counted by the read limiter. |
| P.11 | `workspace_package_requests` + `PackageRequestLogImporter` (every minute: rotate the gateway log, map source → workspace network → workspace, count downloads; 30-day retention). |
| P.12 | `GET /api/v1/projects/{id}/package-requests` (owner only). |
| P.13 | `PackageStorageReporter`: daily size/count log of the npm and crates caches. |
| Extra | Fail-fast retries: `npm_config_fetch_retries=1`, `fetch_retry_mintimeout=2000`, `fetch_retry_maxtimeout=5000` (pnpm reads them), `YARN_HTTP_RETRY=1`. |
| Fixes | Instance label `securedev.instance` on every Docker object (I2-B1); original request path in the gateway log (I2-B2); terminal input held until the shell is ready (I2-B3). |

## 2. Results

### Checkpoint 1 (real Docker, `PackageGatewayDockerTest`): 6/6 PASS
405 for PUT/POST/DELETE/PATCH/login; 404 unknown routes; publish/sign-up/unpublish refused directly by
Verdaccio; tarball URLs point at the gateway; scoped names work; cached package served with egress cut;
200 parallel GETs all 200; 2,000 requests → 429; access log without headers.

### Part 2 live check: 16/16 PASS

| Check | Result |
|---|---|
| Proxies healthy, started events audited; lockdown (non-root, read-only, no caps, no-new-privileges, limits, only storage writable) | PASS |
| `npm init -y` + `npm install express` in `frontend/` (65 packages, 8 s; lockfile URLs → gateway) | PASS |
| `pnpm add` in a temp folder | PASS |
| Reinstall with both proxies cut off from the internet (npm 2 s, pnpm 0.6 s; an uncached package fails) | PASS |
| `npm publish` / `npm login` / `npm unpublish` → 405 at the gateway; token never logged | PASS |
| `github:` dependencies (npm and pnpm) fail | PASS |
| URL tarball dependency fails | PASS (took 60+ s → fixed in Part 3, see fail-fast) |
| Only `packages` reachable; owner container (IP + name), gateway's other IPs, Verdaccio, internet, GitHub, Docker host blocked | PASS |
| `node_modules` hidden in explorer, file API (404, any case) and `changes` | PASS |
| Discard of `frontend/package.json` + `package-lock.json` → workspace clean | PASS |

### Part 3 live check

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Rust crate with one dependency (`itoa = "1"`) via `cargo build` / `cargo run` | member | builds through the crates cache | `cargo build` OK (7.7 s, then 1.1 s), prints `RUST_OUTPUT 2026`, `itoa` 1.0.19 | PASS |
| 1b | Fresh `npm install` / `pnpm add` | member | works | `ms` OK (from the member's local cache), `picocolors` 1.1.1 OK | PASS |
| 2 | `GET /api/v1/projects/2/package-requests` shows the member's npm/pnpm/crates downloads | owner | rows | **`[]`** (see I2-B2) | FAIL → fixed, re-run below |
| 2b | Same route as member / without session | member / none | 403 / 401 | 403 "Only the project owner can see package requests" / 401 | PASS |
| 3 | Remove secureDevUser1 (member 6) | owner | workspace, container, cache, network gone; audited | 204; container, network `securedev-ws-26c379ea`, work tree, cache, git store, workspace and container rows all gone; gateway left that network; audit 308 PROJECT_MEMBER_REMOVED, 309 WORKSPACE_DELETED, 310 WORKSPACE_CONTAINER_STOPPED; member now 404 | PASS |

### Re-run of step 2 after the fixes (member re-invited, fresh workspace `ws-712f435f`)

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| R1 | First terminal on a brand-new container, whole command sent at once: `cargo build` (itoa), `npm install is-number@7.0.0`, `pnpm add picocolors@1.1.1` | member | all work, no input lost | cargo build 4.2 s, `RUST_OUTPUT 2026`; npm 1 package in 1 s; pnpm 0.6 s; nothing lost (I2-B3 fixed) | PASS |
| R2 | Gateway log has the ORIGINAL paths | — | `/npm/…`, `/crates/dl/…` | `/crates/dl/itoa/1.0.19/download`, `/npm/is-number/-/is-number-7.0.0.tgz`, `/npm/picocolors/-/picocolors-1.1.1.tgz` | PASS |
| R3 | Owner `GET …/package-requests` after the importer ran | owner | npm and crate rows | 3 rows for `ws-712f435f` / secureDevUser1: NPM picocolors 1.1.1, NPM is-number 7.0.0, CRATES itoa 1.0.19 (count 1 each) | PASS |
| R4 | Same route as member / without session | member / none | 403 / 401 | 403 "Only the project owner can see package requests" / 401 | PASS |
| R5 | New objects carry the instance label | — | `securedev.instance=local` | gateway, Verdaccio, member container and network: `local` | PASS |

Real-Docker tests added in Part 3 (`WorkspaceToolchainPackagesDockerTest`, real node/pnpm/rust): npm and pnpm
fail from a non-registry URL within 15 s with a network error code; npm installs through the gateway;
`cargo fetch` + `cargo run` with `itoa` through the crates cache.

## 3. Bugs

| Id | Severity | Status | Description |
|---|---|---|---|
| I2-B1 | High (live data) | **Fixed** | Running `mvn test` removed LIVE workspace containers and (since I2) their networks: Spring test contexts used the real Docker socket with the H2 database and ran the scheduled idle reaper, so live workspaces looked like orphans ("2 orphan(s) removed, 2 orphan network(s) removed"). **Fix:** (1) `@EnableScheduling` is behind `securedev.scheduling.enabled`, false in tests; (2) every container and network SecureDev creates carries `securedev.instance=<id>` (`local` for the app, a random id per test run), and the Docker runtime only ever inspects, stops, removes, reaps or reuses objects with ITS id (the reaper, orphan cleanup, network sweep and proxy service all go through it). Objects from before the label are adopted only with `securedev.instance.adopt-unlabelled=true` (app: on; tests: off). **Test:** `ForeignDockerObjectsDockerTest` (3): containers and networks of another instance and unlabelled ones, looking exactly like orphans, are never seen, stopped or removed; a positive control shows the cleanup still removes this instance's own orphans. Verified: the full `mvn test` run left all live objects identical. |
| I2-B2 | High (P.11/P.12 did nothing live) | **Fixed** | The gateway logged `$uri` AFTER its internal rewrite (`/picocolors/-/…tgz`, `/crates/<name>/<name>-<version>.crate`), so the importer never matched. **Fix:** `set $securedev_request_path $uri;` at server level (before any location rewrite) and the log format uses it; image rebuilt. **Test:** `PackageRequestEndToEndDockerTest`: a real npm tarball and a real crate downloaded through the real gateway become rows in `workspace_package_requests`, and the owner endpoint lists them. Live re-run R1–R4 passes. |
| I2-B3 | Medium | **Fixed** | Terminal input sent before the shell was ready could be lost (input before the shell was attached was dropped, and bash can discard input typed before its line editor is set up). **Fix:** a per-terminal input gate holds early input (max 256 KB, else close 1009) and sends it in order once the shell printed its first output plus 200 ms, or after 1.5 s if it prints nothing. **Tests:** `TerminalWebSocketApiTest.inputSentBeforeTheShellIsReadyIsDeliveredOnceItIs` (a slow-starting fake shell that discards early input like bash; fails without the gate) and `TerminalInputGateTest` (3). Live: R1 on a brand-new container. |
| — | — | Fixed during development | Gateway template folder unreadable (`COPY --chmod` on the created folder); scoped package names → 400 (raw `%2f` path); `@Autowired` missing on `PackageProxyServiceImpl` (whole context failed); slow failure for URL dependencies (fail-fast retries). |

Test-tool note (not a product bug): the terminal client sends commands to an interactive bash, where `!` in
double quotes triggers history expansion; use single quotes or `set +H`.

Event during the re-run: removing the K test files on GitHub also removed spendlens from the SecureDev App, so
SecureDev disabled project 2 (audit 321, `APP_ACCESS_REMOVED`) and removed the owner's container (audit 322), as
designed. After the repo was re-added, the owner reconnected (audit 328 `PROJECT_ENABLED`); project 2 is ACTIVE.

## 4. Security confirmations

- Workspace containers reach only the gateway: verified live and with real-Docker tests (other workspace by IP
  and name, gateway's other addresses, Verdaccio, internet by IP and name, GitHub, Docker host all blocked).
- Each workspace has its own internal network; the spec factory refuses any other network name.
- Only GET/HEAD pass the gateway; publish, login, unpublish and sign-up are refused (gateway 405 and Verdaccio).
- Credentials and cookies are stripped from every proxied request; the access log has method, path, status,
  source and time only (fake tokens and `Authorization` values never appear).
- Proxies: non-root, read-only root, all capabilities dropped, no-new-privileges, CPU/memory/process limits
  without swap, only their storage folder writable, images pinned by digest, `managed-by` + `securedev.role`.
- Links planted by a member (Cargo config) or by the gateway (access log) are never followed.
- `node_modules` never appears in the file API, explorer or git changes, and is never committed.
- Owner-only package request view; no source addresses in responses.
- Tests and other installations can never touch this installation's Docker objects (instance label), and
  scheduled jobs never run in tests.

## 5. Cleanup

- **GitHub:** nothing new in I2 (the K items in `feature-k-status.md` still apply).
- **Member secureDevUser1:** removed (workspace `ws-26c379ea` deleted), then re-invited (member 7, folder
  `frontend`) with a fresh workspace `ws-712f435f`. Its private cache holds `~/.cache/rust-check` (test crate);
  `/tmp/n` and `/tmp/p` go when its container stops.
- **Project 2:** reconnected (ACTIVE); build files back to `["package.json"]` (`k-root.json` removed, audit 330).
- **Owner workspace `ws-dcf9754e`:** container removed while the project was disabled; recreated on the next
  terminal open (files intact).
- **Docker:** images `securedev-package-gateway:1`, `securedev-npm-proxy:1`, and the pulled bases
  `nginxinc/nginx-unprivileged:stable-alpine`, `verdaccio/verdaccio:6`; networks `securedev-egress`,
  `securedev-packages-backend`; containers `securedev-package-gateway`, `securedev-npm-proxy` (managed by the app).
- **`backend/package-store/`:** Verdaccio cache (express and dependencies, is-number, left-pad, picocolors, …) and
  the crates cache (itoa); git-ignored.
- `workspace_package_requests`: 3 rows for `ws-712f435f` (picocolors, is-number, itoa); they expire after 30 days.

## 6. Project status

| Feature | What | Status |
|---|---|---|
| A–H | Sign-in, projects, workspaces, App tokens, performance, branches/PRs, webhooks, anti-leak | done |
| I | Browser terminal, hardened containers, toolchains, build files | done |
| **I2** | **Package installs without internet** | **done (no open bugs)** |
| I3 | Project services | pending |
| I4 | App preview | pending |
| J | Server hardening | pending |
| K | Update from main, notifications, announcements, safe saves | done |
| T | Pre-push test gate | pending |

## 7. Follow-ups

**For J:**
- `securedev.instance.adopt-unlabelled=true` in the app: needed only for objects created before instance labels.
  Turn it off once none remain (they are replaced as containers are recreated; check with
  `docker ps -a --filter label=managed-by=securedev` for objects without `securedev.instance`).
- Project invites still work while a project is disabled (seen in the re-run): decide whether that is wanted.
- On Linux, the storage folders must belong to uid 101 (gateway) and 10001 (Verdaccio).
- Docker address pools: one network per workspace (kept while the container is only stopped) needs
  `default-address-pools` sized for many workspaces.
- Proxy storage cleanup policy (only the daily size report exists).
- mise installer downloads still go direct (I-O4).
- Package request rows for a workspace's last minute are lost if the workspace (and its network) is deleted before
  the next import.

**Later:**
- I2b: shared prebuilt layers; private company registries (no credentials in proxies today).
- yarn 1 has no retry setting (only yarn 2+ got `YARN_HTTP_RETRY=1`).
- Both proxies are recreated on every app start (caches survive); running installs are interrupted then.
