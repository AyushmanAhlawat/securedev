# J — Hardening plan (for approval)

Every J item from `docs/project-notes.md` (J list and open gaps) and the `backend/api-tests/feature-*-status.md`
follow-ups, grouped into five parts. Nothing here is started until Ayushman approves the plan.

**Marks:** **BLOCKS** = must be done and verified before go-live (VPS with real users) · **Before** = strongly
recommended before go-live, not a hard stop · **After** = can follow go-live · **Decide** = a product decision, not
engineering work. *(new)* = not in the notes yet; added because the part needs it.

## Order and why

| Order | Part | Why this position |
|---|---|---|
| 1 | **J1 Production server safety** | Everything else runs on this machine: the user, rootless Docker and uid mapping decide file ownership, paths and what the other parts configure. Doing it later would mean redoing J4/J5 setup. |
| 2 | **J2 Web / TLS** | Nothing can be exposed to the internet without it; cookie and preview-domain rules depend on the final hostnames. |
| 3 | **J4 Logging + backups** | Must exist before the first real data: a restore that was never tested is not a backup, and logs must be secret-free from day one. |
| 4 | **J5 Limits + cleanup + images** | Before users arrive: one workspace must not be able to fill the disk; the images must have had a vulnerability scan. |
| 5 | **J3 Redis** | Only needed for more than one backend instance or for restarts without side effects. A single-instance go-live works without it (with the restart effects listed in J3), so it comes last — unless Ayushman wants zero sign-outs on deploys, then it moves before go-live. |

## Already closed (listed so nothing is counted twice)

| Item | Where it was closed |
|---|---|
| CSRF decision for session-cookie writes | O2 (XSRF-TOKEN cookie + header, `CsrfAndCorsApiTest`) |
| Flyway instead of Hibernate DDL (incl. G-O4 rename) | O1 (V1…V11) |
| "No VPS until C2-B1/B2/B3 and G3 are fixed" | C2 security fix (file helper in the container, pause around host git) — fixed and tested; the x86_64 verification is J1.6 |
| Create file / folder API (I3-G1) | C2 Part 1 |
| G-O2 / I3-O1 open workspaces pick up `main` | K |
| H-O2 limits on more than one server | moved into J3 |
| F-FU2 / G-FU1 member push checks | live checks in `docs/browser-session.md` |

## J1 — Production server safety

| # | Item | Source | What "done" means | Mark |
|---|---|---|---|---|
| J1.1 | Backend runs as its own non-root user | *(new, implied by I decision 7)* | systemd service user `securedev`, no login shell, owns only the data folders; no `sudo`; the unit has `NoNewPrivileges`, `ProtectSystem=strict`, `ReadWritePaths=` the data folders. Check: `ps` shows the user; writing outside the data folders fails. | **BLOCKS** |
| J1.2 | Rootless Docker + uid mapping check | I decision 7, I follow-ups | Docker daemon in rootless mode for that user; a start-up check that the backend can read/write a workspace file created by uid 1000 inside a container (and the reverse). The backend refuses to start when the mapping is wrong. | **BLOCKS** |
| J1.3 | Linux file ownership | I2, I3, I4 follow-ups; J list | Package storage owned by uid 101 (gateway) / 10001 (Verdaccio) after mapping; service data uid 999 (postgres checks it); preview gateway config readable by uid 101; work-tree files written by host git end up as uid 1000 (the file API already writes as dev). One script prepares the folders; a test on Linux checks each. | **BLOCKS** |
| J1.4 | seccomp / AppArmor review | I follow-ups | Docker's default seccomp profile confirmed active for every container type; AppArmor `docker-default` (or a SecureDev profile) applied; a review note of what workspace containers can still do. gVisor stays optional. | **BLOCKS** (review) · gVisor **After** |
| J1.5 | Docker address pools | I2 follow-ups | `default-address-pools` sized for one network per workspace (e.g. 10.200.0.0/14 in /24s ≈ 1024 networks) and a pre-flight check that refuses to start workspaces when the pool is nearly used. | **BLOCKS** |
| J1.6 | C2-G5: file helper on real x86_64 | J list, C2 | On the VPS (Linux ≥ 5.6): the helper's `self-test` passes (openat2/renameat2), the race probes (`WorkspaceWriteRaceProbeTest`, `WorkTreePauseRaceProbeTest`) and `FileHelperKernelDockerTest` pass there. The Mac's amd64 emulation can't prove this. | **BLOCKS** |
| J1.7 | `adopt-unlabelled` off | I2/I3 follow-ups | `securedev.instance.adopt-unlabelled=false` in production (a new server has no pre-label objects). | **BLOCKS** (config) |
| J1.8 | Installer egress | I-O4 | The installer container reaches only the download hosts in the pinned lock / mise registry (an egress allow-list through a proxy), not the whole internet. | **Before** |
| J1.9 | Per-user limits across workspaces | I, I4 follow-ups | Caps per user: running containers, setups, test runs and previews at once (today they are per workspace). | **Before** |
| J1.10 | mysql:8 / postgres:16 real-Docker tests | I3 follow-ups | Both start with a dev password value, data folder ownership correct on Linux (postgres). | **Before** |
| J1.11 | Docker needed at start-up | C2 leftovers | Documented as a requirement; the start-up message says what is missing. | **After** |
| J1.12 | mongosh signature check | I3 follow-ups | Image build checks MongoDB's signature, not only the SHA256 recorded at choice time. | **After** |

## J2 — Web / TLS

| # | Item | Source | What "done" means | Mark |
|---|---|---|---|---|
| J2.1 | HTTPS for app and API | *(new: deployment)* | TLS at a reverse proxy (Caddy or nginx), HTTP → HTTPS redirect, HSTS; the backend listens on localhost only. | **BLOCKS** |
| J2.2 | Secure cookies | I4 follow-ups | `SDSESSION` `Secure`, `HttpOnly`, `SameSite=Lax`; `XSRF-TOKEN` `Secure`; set by profile. | **BLOCKS** |
| J2.3 | Separate preview domain + wildcard TLS + `__Host-` cookie | I4 follow-ups, J list | Previews on their own registrable domain (never a subdomain of the API's), `*.preview-domain` wildcard certificate, `public-scheme=https`, `secure-cookie=true` with the `__Host-` prefix, the preview listener behind the TLS proxy. | **BLOCKS** if previews are on (else previews stay off) |
| J2.4 | Proxy-aware client IP | *(new)*; affects every rate limit and audit | `X-Forwarded-For` trusted only from the proxy's address (Spring `ForwardedHeaderFilter` / server.forward-headers-strategy + trusted proxies); rate limiters and audit use the real client address. Without it every user shares the proxy's address: one person can lock everyone out. | **BLOCKS** |
| J2.5 | Refuse-start checks | I4 follow-ups; *(new)* | The app refuses to start when: the preview suffix is under (or equal to) the API's domain; `secure-cookie=false` with an https public URL; a CORS origin is `http:` in production; a required secret is missing or a default; the generated-password auto-configuration is active. | **BLOCKS** |
| J2.6 | CORS origins for production | O2 | `securedev.web.allowed-origins` = the production frontend only. | **BLOCKS** (config) |
| J2.7 | Security headers for the SPA | *(new)* | CSP (no inline scripts; Monaco/xterm workers allowed from self), `frame-ancestors 'none'`, `Referrer-Policy`, `X-Content-Type-Options`. | **Before** |

## J3 — Redis (shared, expiring state)

What moves (today in memory, per server instance):

| State | Today | Restart effect today |
|---|---|---|
| HTTP sessions (the session row stays in MySQL) | Spring in-memory sessions | everyone signs in again |
| Rate limits and cooldowns: sign-in/IP/company (`AuthRateLimiter`), file reads (H), writes (C2), security events, setup and test-run cooldowns | in memory | limits reset |
| Tickets: terminal, preview, MFA, authenticator enrolment, GitHub connect state | in memory | open sign-ins/previews/terminals must restart |
| Preview state: open previews, preview cookies, turned-off projects; terminal registry | in memory | previews closed (terminals close anyway with the socket) |
| Pending default-branch updates (K) | in memory | a MAIN_UPDATED notification can be missed |
| Service failure reasons (I3) | in memory | a failed service shows NOT_STARTED until the next open |

Rules for every key:

| Rule | What |
|---|---|
| TTL on every key | equal to the thing's own lifetime (ticket 30 s, session idle timeout, rate window); no key without one |
| Key prefixes | `securedev:<env>:<kind>:<company>:<id>` so one environment or company can be inspected/cleared alone |
| Never the only copy of durable data | MySQL stays the source of truth (sessions, runs, audit); losing Redis means "sign in again / limits reset", never lost data |
| Access | password + TLS (or a Unix socket), bound to localhost/private network, no public port; `maxmemory` with `volatile-ttl` eviction |
| Tests | an embedded/real-Docker Redis in tests; the same behaviour tests run against both stores |

| # | Item | Mark |
|---|---|---|
| J3.1 | Spring Session on Redis (sessions survive deploys) | **Before** if deploys must not sign users out; else **After** |
| J3.2 | Rate limits and cooldowns on Redis | **After** (single instance) · **BLOCKS** for more than one instance |
| J3.3 | Tickets, preview/terminal state, pending updates, service failures on Redis | **After** (single instance) · **BLOCKS** for more than one instance |

## J4 — Logging + backups

| # | Item | Source | What "done" means | Mark |
|---|---|---|---|---|
| J4.1 | Security log vs error log | *(new)*; G/H logging reviews | Two files: a security log (sign-ins, lockouts, bypasses, access refusals — mirrors the audit, ids only) and the application/error log; JSON lines. | **BLOCKS** |
| J4.2 | File rotation | *(new)* | Rolling by size and day, capped total size, compressed; no unbounded `stdout` capture. | **BLOCKS** |
| J4.3 | No secrets in logs | F/G/H logging reviews, J list | Generated-password start-up line gone (auto-configuration excluded); git output redaction covers every log line; token rejections only fixed messages; the gate's leak scan run against a production-profile start-up log. | **BLOCKS** |
| J4.4 | Cap `GITHUB_WEBHOOK_REJECTED` audit rows | G follow-ups, J list | Unsigned spam counted per minute (one row per window with a count), never a row per request. | **BLOCKS** |
| J4.5 | Scheduled backups with a tested restore | *(new: user request)* | Nightly `mysqldump --single-transaction` (encrypted, kept 14 days + monthly) and the data folders (git stores and mirrors; workspaces optional; service data excluded — dev data) copied off the server; a restore drill: restore into a scratch MySQL + folders, start the app, sign in, open a workspace — documented and repeated quarterly. | **BLOCKS** |
| J4.6 | Retention jobs | K, I2 follow-ups, J list | 90-day notification cleanup; audit retention decision; package request rows of a deleted workspace imported before its network goes. | **Before** |
| J4.7 | Duplicate-notification race log noise | K follow-ups | The unique-key violation is handled quietly (debug, not ERROR). | **After** |

## J5 — Limits, cleanup, images

| # | Item | Source | What "done" means | Mark |
|---|---|---|---|---|
| J5.1 | Disk limits | I3 follow-ups; *(new)* | Size limits per workspace (work tree + cache) and per service data folder (~300 MB mongo today), enforced (filesystem project quota or Docker storage options); disk-usage alert at 80 %. | **BLOCKS** |
| J5.2 | Proxy and cache cleanup | I2 follow-ups, J list | Verdaccio storage capped and pruned (nginx caches already have `max_size`); toolchain store cleanup (30 days) confirmed on the server; a weekly size report alert. | **Before** |
| J5.3 | Image rebuild + vulnerability scan | *(new: user request)* | Monthly rebuild of all six images with refreshed digests and pins; a scanner (tool needs approval, e.g. Trivy) blocks on critical findings; the first scan before go-live. Rebuilt images recreate workspace containers on next open. | **BLOCKS** (first scan) · monthly **After** |
| J5.4 | Base image size | I3 follow-ups, J list | 1.89 GB (tauri 2.82 GB) reduced where cheap (e.g. mongosh's bundled Node, apt caches, docs). | **After** |
| J5.5 | EXPLAIN index review | *(new: user request)* | `EXPLAIN` on the hot queries (audit list, alerts, Home, package requests, test runs, sessions, view state) on a seeded production-size dataset; missing indexes added in one migration. | **Before** |
| J5.6 | Network tests without the internet | J list | A local registry mirror for the `network`-tagged tests. | **After** |

### Small decisions (Decide; none blocks go-live)

| Item | Source |
|---|---|
| Project invites while a project is disabled: allowed or not | I2/I3 follow-ups |
| O5-G1: slug availability for verified sign-ups — keep the rate limit, add a CAPTCHA or lower it | O5 |
| Per-workspace preview gateway instead of one shared gateway | I4 follow-ups, J list |
| Preview: per-project blocked paths / response size cap; hide tool-internal ports; WebSocket counts in audit; preview for owners/shared links | I4 follow-ups, J list |
| Alerts and feed by SSE/WebSocket instead of the 60 s poll | J list, K follow-ups |
| W1-G1: server-side file index for quick open | J list |
| O3-G1 folder change with a workspace; O3-G2 hand a project over; O3-G3 admins changing settings without joining | J list |
| T-G2: Gradle toolchain + Gradle distribution proxy | T |
| yarn 1 has no retry setting; proxies recreated on every app start interrupt running installs | I2 follow-ups |
| Error bodies: safe reason messages everywhere (mostly done) | F follow-ups |

## Go-live gate (summary)

All **BLOCKS** items: J1.1–J1.7, J2.1–J2.6 (J2.3 only with previews on), J4.1–J4.5, J5.1, J5.3 (first scan); plus J3.2/J3.3
if more than one backend instance runs. Each part ends with the usual gate (backend + network + frontend tests, leak
scan) and a checkpoint report; J1.2, J1.3 and J1.6 also need a check on the real Linux VPS.
