# Feature I4 — App preview

Status: **DONE, no open bugs.** Both parts built, checkpointed and live-checked (17/17 PASS, including a real
browser with Vite HMR). Three bugs were found and fixed during Part 2 (see §3).
Tests: `mvn clean test`: **363 run, 0 failures, 0 errors, 1 skipped** (326 before I4; Part 1: 342). The leak scan
of the test log was clean, and every run left the live containers and networks untouched (12 objects identical,
0 test leftovers).

## 1. Summary

A member runs a dev server in their terminal and opens the running app in their own browser through SecureDev:
no published workspace ports, no internet for the workspace, nobody but the workspace's own user can reach it, and
HMR (WebSocket) works.

```
browser ──► 127.0.0.1:8081  SecureDev preview listener (own origin: http://<previewId>.preview.localhost:8081)
              cookie, fetch metadata, blocked paths, rate, service ports, body limit, header stripping, counters
          ──► 127.0.0.1:<random>  securedev-preview-gateway (nginx, locked down)
              per-start key + edge network + EXACT allowed target, or 403
          ──► <workspace container address on ITS OWN workspace network>:<port>  (the dev server)
```

### Part 1: design and plumbing

| Item | What |
|---|---|
| Second listener | Extra Tomcat connector on 127.0.0.1:8081 (configurable host suffix, scheme, public port, Secure cookie for production). A filter that runs FIRST answers every 8081 request itself: the API, its session and Spring Security never run there. A preview host on 8080 gets the fixed 404. Tests use a random port. |
| Project switch | `GET` (members) / `PUT` (owner only) `/api/v1/projects/{id}/preview-settings`; `shared_projects.preview_enabled` (default false); audited `PREVIEW_SETTING_CHANGED` only when it changes. Off: open previews close, their cookies get the fixed 403 page, opening gets 403. On again: old cookies are unknown (404). |
| Open / list / close | `POST /api/v1/workspaces/{id}/previews {port}` (workspace user only; 1024–65535; never a confirmed service's port; max 3 per workspace, 409; starts the container like the terminal does) returns a URL with a one-time ticket. `GET …/previews`: OPEN / NOT_LISTENING / LOCALHOST_ONLY (with "start the dev server with --host 0.0.0.0"), plus listening ports from `cat /proc/net/tcp /proc/net/tcp6` as `dev` only (never command lines or env; never starts the container). `DELETE …/previews/{port}`. |
| Ticket → cookie | Ticket: 32 random bytes, only its SHA-256 kept, single use, 30 s, valid only on its own preview host. Exchange: `303 → /` with `securedev_preview=…; Max-Age=28800; Path=/; HttpOnly; SameSite=Lax` (host-only: no Domain), bound to user + workspace + port. Unknown or expired cookie: fixed 404 page. |
| `HOST=0.0.0.0` | SecureDev's value after the project's env values; a project's own `HOST` wins. (Vite ignores `HOST`: it needs `--host 0.0.0.0`; the status says so.) |

### Part 2: gateway and forwarding

| Item | What |
|---|---|
| Gateway image | `docker/preview-gateway` → `securedev-preview-gateway:1` (26 MB, the package gateway's digest-pinned nginx-unprivileged; no entrypoint scripts, no access log, setuid bits removed). |
| Gateway container | Started on the first preview open. Non-root 101, read-only root + tmpfs, all capabilities dropped, no-new-privileges, CPU/memory/process limits, `managed-by` + `securedev.instance` labels. Published on **127.0.0.1 only** (random host port). Its config folder (key, edge subnet, allowed targets, generation) is mounted read-only; folder 0700, file 0600, git-ignored. |
| Gateway rules | Every request needs this start's key (new per start), must come from the edge network, and must name **exactly** an allowed `address:port`: one per open preview, the address Docker reports for that workspace container on its OWN network. Never a private range or another port. Joins a workspace network on the first open preview, leaves it after the last. Changes are applied with SIGHUP and confirmed through a generation number (re-sent if not applied). Its own refusals and "nothing listening" answers are marked, so the backend shows fixed pages. |
| Request checks | `Sec-Fetch-Site`: non-navigation requests only `same-origin` / `none` (same-site blocked: all `*.preview.localhost` hosts are same-site); navigations GET/HEAD only. Blocked paths (fixed 403) in every percent-encoded form: `/@fs/`, any `.git`, `.env*` or `.securedev` segment, `node_modules/.cache`, `..`, `/__securedev/`. Rate limit 200 req/s, burst 1000 per preview (429). Service ports re-checked at forward time (5 s cache). Body 10 MB (413). Upstream timeout 60 s (504). |
| Request handling | Removed: the preview cookie, `JSESSIONID`, `XSRF-TOKEN` (the app's own cookies pass), `Authorization`, `Proxy-Authorization`, `X-Forwarded-*`, `Forwarded`, `X-Real-IP`, client-sent `X-SecureDev-*`. `Host`, `Origin` and `Referer` become `localhost:<port>` (dev servers' host checks pass). |
| Response handling | Always `Cache-Control: no-store`, `X-Robots-Tag: noindex, nofollow`, `Referrer-Policy: no-referrer`, `Content-Security-Policy: frame-ancestors 'none'` (added to the app's own CSP). A `Set-Cookie` with a Domain wider than the preview host, or named like SecureDev's cookies, is dropped. Absolute redirects to the dev server's own `localhost` stay on the preview origin. |
| WebSockets (HMR) | Connects to the dev server first, then completes the browser handshake with the subprotocol the dev server chose (e.g. `vite-hmr`). Only the preview's own `Origin` may connect. Messages ≤ 1 MB, idle close after 30 min, at most 20 per preview; closing the preview closes them at once. |
| Lifecycle | `WorkspaceContainerService` publishes `WorkspaceContainerEndedEvent` BEFORE a container stops (including the idle reaper), is replaced (new address, env or image change) or is removed: its previews close and the gateway leaves the network before the network goes. A deleted workspace or a disabled project also closes its previews. Preview traffic counts as workspace activity (at most every 30 s). |
| Audit | `PREVIEW_OPENED` "ws: port N"; `PREVIEW_CLOSED` "ws: port N, R requests, B bytes (reason)"; `PREVIEW_SETTING_CHANGED` "preview turned on/off"; `PREVIEW_HIGH_VOLUME` once per window above 50 MB in 10 min. Counts and sizes only: never paths, bodies, headers, hosts or addresses. |

## 2. Results

### Checkpoints
- Checkpoint 1 (Part 1): **342** tests passed (+16).
- Checkpoint 2 (Part 2): **363** tests passed (+21), including `PreviewDockerTest`: 7 ordered steps against real Docker
  (a Python HTTP + WebSocket dev server in a hardened workspace container, the real gateway, raw browser-style sockets).

### Live check (spendlens, project 2; member workspace `ws-712f435f`; Vite 8.4.5)

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Member `PUT …/preview-settings` | member | 403 | 403 | PASS |
| 1 | Owner turns preview on | owner | 200, audited | 200; audit 384 "preview turned on" | PASS |
| 2 | Member terminal: `HOST`, `npm install -D vite` (via the package gateway), index.html + self-accepting main.js, `npm run dev -- --host 0.0.0.0 --port 5173` in the background | member | dev server up | `HOST=0.0.0.0`; 15 packages in 41 s; "VITE v8.4.5 ready", Network `172.21.0.3:5173` | PASS |
| 3 | `POST …/previews {5173}` + status | member | 201, OPEN | 201; OPEN (all interfaces); audit 390 "ws-712f435f: port 5173" | PASS |
| 3 | curl: ticket → cookie → page | member | 303 → 200 | 303 `Location: /`, cookie `Max-Age=28800; Path=/; HttpOnly; SameSite=Lax` (no Domain); page 200 with `no-store`, `noindex`, `no-referrer`, `frame-ancestors 'none'`; `/@vite/client` + `/main.js` (with `import.meta.hot`) served; same ticket again 404 | PASS |
| 3 | Ayushman opens it in the member's private window (own ticket via the clipboard command) | member | page loads | "Hello from SpendLens (v1)" | PASS |
| 4 | Edit main.js → HMR | member | update without reload | Vite log "hmr update /main.js"; heading "Hello from SpendLens (v2, live via HMR)", "page loaded at" unchanged (confirmed in the browser) | PASS |
| 5a | Owner's API session cookie on the member's preview; owner `GET`/`POST …/previews` on the member's workspace | owner | 404 | 404 / 404 / 404 | PASS |
| 5b | Member's API session cookie alone on the preview | member | 404 | 404 | PASS |
| 5b | API route on 8081 with `Host: localhost` + API cookie; preview host on 8080 | member | fixed 404, never the API | 404 "Preview not found" / 404 | PASS |
| 5b | API route on the preview host with preview + API cookie | member | only the app's answer | 200 from Vite (its fallback page), 0 SecureDev API fields | PASS |
| 5c | `/@fs/etc/passwd`, `/.env`, `/%2eenv`, `/.git/config`; a same-site fetch (control: `/main.js` 200) | member | 403 | 403 each | PASS |
| 5d | Open port 27017 / 6379 / 80 | member | refused | 400 "Port 27017 belongs to the project's mongo service and cannot be previewed" / 400 / 400 | PASS |
| 6 | Owner turns preview off | owner | 403, gateway leaves | preview 403 "App preview is turned off for this project."; gateway networks `edge + securedev-ws-712f435f` → `edge` only; open 403; status: 0 previews | PASS |
| 6 | Owner turns it on again; the old cookie | owner / member | old preview stays closed | 200; old cookie 404 | PASS |
| 7 | Audit | — | counts only | 384 on; 390 opened "port 5173"; 393 off; 394 closed "port 5173, 11 requests, 237175 bytes (preview turned off)"; 395 on; 0 preview rows with a path, cookie, app text, host or address | PASS |
| 7 | Live gateway | — | locked down | uid 101, read-only root, cap-drop ALL, no-new-privileges, 256 MB / 256 pids / 1 CPU, labels `managed-by` + `instance=local`, published `127.0.0.1:53435` only, config mount read-only (0700/0600) | PASS |

## 3. Bugs and findings

| Id | Severity | Status | Description |
|---|---|---|---|
| I4-B1 | High | Fixed (Part 2) | **Stale gateway config after a close.** Replacing the config file by rename gave it a new inode; Docker Desktop's file sharing briefly showed it as missing, nginx's reload failed ("preview.conf: No such file") and it KEPT the old config, which still allowed a closed target (the backend no longer forwarded to it). Fix: write in place + fsync, re-send SIGHUP until the new generation answers, and leave the network BEFORE rewriting the config. Covered by the Docker test. |
| I4-B2 | Medium | Fixed (Part 2) | The generation check used a pooled HTTP client, so after a reload it could reach an old nginx worker over a kept-alive connection. Now a fresh connection per check. |
| I4-B3 | Low (test) | Fixed (Part 2) | The Docker test failed only after `mvn clean`: a mount folder created in `target/` moments before `docker create` looked missing to Docker Desktop. The test keeps its mounts in its own temp folder. |
| — | Note | — | Vite ignores `HOST`; members start it with `--host 0.0.0.0` (the status shows LOCALHOST_ONLY with that hint otherwise). |
| — | Note | — | The status lists every listening port ≥ 1024 except project services, including dev tools' internal localhost-only ports (Vite/npm: 34301 here). Harmless (not reachable); could be filtered later. |
| — | Note | — | The open URL's ticket lasts 30 s, so it must be opened right away (the live check used a copy-to-clipboard command). The frontend will open it directly. |

## 4. Security confirmations

- The preview never shares an origin with the API: own host, own listener; SecureDev's session cookie is never
  sent there (host-only on `localhost`), never read there, never forwarded to the app; the API never answers there.
- Only the workspace's own user can open, see or use a preview (ticket + cookie bound to user, workspace, port and
  preview host); the owner and other members get 404.
- No workspace port is published; only the gateway is, on 127.0.0.1. The gateway answers only the backend (key +
  edge network) and only for exact open targets; another workspace reaching it on its own network gets 403.
- Workspaces still have no internet and cannot reach each other (real-Docker test: no 1.1.1.1, no DNS, no route
  from B to A's dev server).
- Source exposure: `/@fs/`, `.git`, `.env*`, `.securedev`, `node_modules/.cache` and `..` are blocked in every
  encoded form; project service ports are never previewable.
- Fetch metadata stops other sites and other previews (same-site) from using a preview cookie; WebSockets only
  from the preview's own origin.
- Logs and audit: counts and sizes only; no ticket, cookie, key, path, header or body (leak scan clean).

## 5. Cleanup

- **Member workspace `ws-712f435f` (uncommitted, on purpose):** `frontend/package.json` (MODIFIED: vite
  devDependency + `dev` script), `frontend/index.html`, `frontend/main.js`, `frontend/package-lock.json`
  (UNTRACKED; the lock file was already there from I3's setup run). Vite is still running in the background on
  5173. How to discard: see the end of this section.
- **Project 2:** preview is ON (turned back on in step 6). No preview is open (step 6 closed it).
- **Docker:** `securedev-preview-gateway` (running, on its edge network only) and network `securedev-preview-edge`;
  image `securedev-preview-gateway:1` (26 MB).
- **Disk:** `backend/preview-gateway/config/preview.conf` (key + targets; git-ignored; replaced on every gateway
  start).

To discard the frontend changes (member session):

1. Stop Vite in the member's terminal: `pkill -f vite`.
2. `POST /api/v1/workspaces/ws-712f435f/changes/discard` with
   `{"paths":["frontend/package.json","frontend/index.html","frontend/main.js","frontend/package-lock.json"]}`.
3. Optional: `rm -rf frontend/node_modules/vite frontend/node_modules/.vite` in the terminal (Vite and its cache;
   node_modules is never committed). If the lock file is needed again, `npm install` in `frontend/` recreates it.

## 6. Project status

| Feature | What | Status |
|---|---|---|
| A–H | Sign-in, projects, workspaces, App tokens, performance, branches/PRs, webhooks, anti-leak | done |
| I | Browser terminal, hardened containers, toolchains, build files | done |
| I2 | Package installs without internet | done |
| I3 | Project services, dev env values, setup commands | done (create-file API planned) |
| **I4** | **App preview** | **done** |
| J | Server hardening | pending |
| K | Update from main, notifications, announcements, safe saves | done |
| T | Pre-push test gate | pending |

## 7. Follow-ups

**Planned before the frontend (carried over from I3):**
- Create file / create folder API (Feature C gap): same path, member-folder, build-file and hidden-path rules as
  save; audit; tests.

**For J:**
- **Production previews MUST use a separate registrable domain from the API** (like `githubusercontent.com` for
  GitHub), never a subdomain of it: cookies and "same-site" are decided by the registrable domain. The app should
  **refuse to start** if `securedev.preview.host-suffix` is under the API's domain (or equal to it).
- Production: a wildcard subdomain with TLS (`*.<preview domain>`), `public-scheme=https`, `secure-cookie=true`
  (the cookie can then use the `__Host-` prefix), the listener behind the TLS proxy.
- In-memory preview state (open previews, tickets, cookies, rate and volume counters) → Redis, so previews survive
  a restart and work with more than one backend instance.
- Per-workspace gateway option: one small gateway per workspace with open previews instead of one shared gateway
  on several workspace networks (stronger isolation, more containers and ports).
- On Linux, the gateway config folder must be readable by uid 101 (Docker Desktop does not check ownership);
  same family as I2/I3's storage ownership items.
- Preview for the project owner or shared links, if ever wanted (today: the workspace's own user only, by design).
- Source-exposure limits: a member's own dev server can still serve any file it can read inside the container
  (the member can read those files anyway); consider a per-project list of extra blocked paths and a size cap per
  response.
- Filter tool-internal localhost-only ports from the status (e.g. 34301 above).
- Count WebSocket messages and bytes per direction in `PREVIEW_CLOSED` (today: bytes to the browser).
