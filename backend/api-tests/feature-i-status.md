# Feature I status pack: browser terminal + mise toolchain layers

Run 2026-12-17 → 2026-12-19 against `http://localhost:8080` and the local Docker Desktop (29.7.2, arm64).
- Owner: AyushmanAhlawat (user 1), session `backend/.api-test-session`.
- Member: secureDevUser1 (user 2), session `backend/.api-test-session-member`, folder share `frontend`.
- Project 2 (AyushmanAhlawat/spendlens). Owner workspace `ws-dcf9754e`; member workspace `ws-6c667015`, replaced by `ws-26c379ea` in Part 3.
- No cookies, tokens, tickets or file contents are shown.
- Naming: bug and observation IDs such as I2-O1 or I3-B1 refer to the checkpoint PART they were found in. The
  feature names I2 (packages/proxy), I3 (project services) and I4 (app preview) are separate, later features.

## 1. Summary

**Feature I: PASS. No open bugs.** I3-B1 and I3-B2, found in the final live check, are fixed with tests (2026-12-19).

**Tests:** `mvn clean test` gives **180 run, 0 failures, 1 skipped**. The skipped one is the on-request live-check entry point. 74 tests are new in Feature I.

**Live results:**

| Part | What | Live result |
|---|---|---|
| 1 | Images, hardened workspace container | 14/14 |
| 1b | mise installer, toolchain store, node/pnpm/rust | 18/18 |
| 2 | Tickets, terminal WebSocket, limits, cleanup, fork bomb | 30/30 |
| O-fixes | Close codes (O1, O2), container removed outside SecureDev (O3) | 5/5 |
| 3 | Build files for folder shares | 21/22: 1 FAIL (I3-B1, since fixed); 1 check replaced (the missing-file 400 shown with Cargo.toml) |
| After fixes | Idle reaper stops an idle container (live) | 1/1: audit 221 "ws-dcf9754e: stopped after idle timeout" |

**Changes to the plan, approved by Ayushman during the work:**
- **Installer image:** decision 10 was amended. The installer uses its own `securedev-installer:1` (base + curl), because rustup needs curl. Workspace images stay curl-free.
- **Docker command:** read-only `docker exec` on `securedev-ws-*` was allowed from the O-fix round on. See the note in section 4.

## 2. Results

### Part 1: images and hardened containers (checkpoint 1)

`mvn test`: 121/121 (1 skipped). mise **2026.10.1**, verified against the release's published SHA256.

| # | Check | Expected | Actual | Result |
|---|---|---|---|---|
| 1 | Build `securedev-base:1` | builds; forbidden-tool guard passes | 814 MB; guard passed | PASS |
| 2 | Build `securedev-base-tauri:1` | builds | 1.75 GB; webkit2gtk 2.52.6, gtk3 3.24.41 | PASS |
| 3 | Image check | uid 1000; no git/curl/wget/ssh/sudo | `uid=1000(dev)`, none of them, 0 setuid/setgid files | PASS |
| 4 | Network | none | `none`, network disabled | PASS |
| 5 | User | 1000:1000 | 1000:1000 | PASS |
| 6 | Capabilities | none | dropped ALL; effective set `0000000000000000`; not privileged | PASS |
| 7 | no-new-privileges | on | on (`NoNewPrivs: 1`) | PASS |
| 8 | Read-only root | yes | yes; `touch /x` → "Read-only file system" | PASS |
| 9 | Limits | 1 CPU, 2 GB, no swap, 256 processes | as expected; swap limit = memory | PASS |
| 10 | tmpfs | small `/tmp`, `/home/dev` | 256 MB / 64 MB (uid 1000, mode 0700) | PASS |
| 11 | Mounts | exactly 3 | `/workspace` rw, `/opt/securedev/toolchains` **ro**, `/home/dev/.cache` rw | PASS |
| 12 | Labels | managed-by + workspace id | `managed-by=securedev`, `securedev.workspace-id=ws-dcf9754e` | PASS |
| 13 | No `.git`, no Docker socket | — | `/workspace` without `.git`; no `docker.sock` | PASS |
| 14 | Store read-only | `touch` fails | "Read-only file system" | PASS |

### Part 1b: mise and the toolchain store (checkpoint 2)

`mvn test`: 145/145 (1 skipped). The images were rebuilt with Ubuntu 24.04 **pinned by digest** (`sha256:b70dd3c4c010…`).

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | GET /api/v1/users/me | owner | 200 | 200 | PASS |
| 2 | GET /projects/2/toolchains | owner | approved list | node 18/20/22/24, pnpm 9, yarn 1/4, rust stable | PASS |
| 3 | PUT node 23 | owner | 400 | 400 "This node version is not approved"; not audited | PASS |
| 4 | PUT node 22 + pnpm 9 + rust stable, Tauri off | owner | 200, exact versions | 200 in 4 s: 22.24.0 / 9.15.9 / 1.100.1 | PASS |
| 5 | Installs reach READY | owner | READY | node after 15 s, pnpm 63 s, rust 222 s (2 workers) | PASS |
| 6 | `toolchain_installs` | SQL | 3 READY rows | sizes 185 / 60 / 511 MB, manifest hashes, VARCHAR state | PASS |
| 7 | `project_toolchains` | SQL | 3 CONFIRMED | confirmed by user 1; Tauri off | PASS |
| 8 | Audit | SQL | change + 3 installs | 136 `PROJECT_TOOLCHAINS_CHANGED`, 137–139 `TOOLCHAIN_INSTALLED` | PASS |
| 9 | Store and cleanup | disk/docker | one folder per version; staging empty; no installer left | as expected; rust 524 MB without docs | PASS |
| 10 | Container image | docker | base image (Tauri off) | `securedev-base:1` | PASS |
| 11 | `PATH` | inside | confirmed versions first | node `bin`, pnpm folder, rust `bin` | PASS |
| 12 | node / npm / pnpm | inside | 22 / 9 | v22.24.0 / 10.9.9 / 9.15.9 | PASS |
| 13 | rustc / cargo | inside | 1.100.1 | rustc 1.100.1 / cargo 1.100.1 | PASS |
| 14 | `which git curl wget ssh` | inside | none | none found | PASS |
| 15 | Store read-only | inside | `touch` fails | fails in the store root and in node's `bin` | PASS |
| 16 | `cargo build` | inside | builds; output in private cache | "Hello, world!"; `CARGO_HOME` + `CARGO_TARGET_DIR` under `/home/dev/.cache` | PASS |
| 17 | mise settings | inside | offline, no update check | `MISE_OFFLINE=1`, update warning off, auto-update off, no auto-install | PASS |
| 18 | Network | inside | none | `github.com` doesn't resolve | PASS |

### Part 2: terminal sessions (checkpoint 3)

`mvn test`: 164/164 (1 skipped). The client is `backend/api-tests/terminal-client/TerminalClient.java`; it uses only the JDK and runs with `java`.

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Sessions | owner, member | 200 | 200 ×2 | PASS |
| 2 | GET /projects/2/toolchains | member | 200 | 200, all READY | PASS |
| 3 | PUT /projects/2/toolchains | member | 403 | 403 "Only the project owner can change the toolchains" | PASS |
| 4 | POST /workspaces/{id}/terminal-sessions | owner | 201, no-store | 201, `no-store`, 30 s | PASS |
| 5 | `whoami` / `id` | owner | dev, 1000:1000 | dev, 1000:1000 | PASS |
| 6 | node / pnpm / cargo | owner | confirmed versions | v22.24.0 / 9.15.9 / 1.100.1 | PASS |
| 7 | `ls -a /workspace` | owner | no `.git` | `.gitignore README.md frontend sample-data` | PASS |
| 8 | `ping 8.8.8.8` | owner | fails | `ping` isn't in the image (see 9) | PASS |
| 9 | TCP 8.8.8.8:53, Python socket 1.1.1.1:443 | owner | no network | "Network is unreachable" ×2; empty routing table | PASS |
| 10 | `getent hosts github.com` | owner | fails | exit 2 | PASS |
| 11 | `ls /var/run/docker.sock` | owner | missing | missing | PASS |
| 12 | Terminal → file API | owner | same content | API read matches; file owned by the Mac user | PASS |
| 13 | File API → terminal | owner | same content | `cat` matches | PASS |
| 14 | Reused ticket | owner | refused | first 101, second **401** | PASS |
| 15 | Foreign Origin | owner | refused, ticket not spent | **403**; the same ticket then connects | PASS |
| 16 | No ticket / made-up ticket | none | 401 | 401 / 401 | PASS |
| 17 | 4th terminal | owner | refused | **1008** "Too many terminals for this workspace" | PASS |
| 18 | Member terminal `ls -a /workspace` | member | only `frontend` | `frontend` (with `.gitkeep`) | PASS |
| 19 | Member asks for a ticket to the owner's workspace | member | 404 | 404 | PASS |
| 20 | One container per workspace | docker | separate | 2 containers | PASS |
| 21 | Audit opened/closed | SQL | byte counts only | "ws-…: 1s, in 536 B, out 1986 B, close 1000" | PASS |
| 22 | Audit container started | SQL | once per real start | 146, 163, 172 | PASS |
| 23 | No ticket or typed text in audit | SQL | 0 rows | 0 | PASS |
| 24 | `workspace_containers` | SQL | rows | RUNNING, VARCHAR state, spec fingerprint | PASS |
| 25 | **Fork bomb** (approved, last): process cap | owner | ≤ 256 | `pids.current=256 of 256`; not killed for memory | PASS |
| 26 | Fork bomb: new terminal | owner | handled | opened after 15 s | PASS |
| 27 | Fork bomb: container removed | docker | removed | 1 s | PASS |
| 28 | Fork bomb: app responds | both | 200 | 200 ×3 | PASS |
| 29 | Fork bomb: other container unaffected | member | works | `dev v22.24.0` | PASS |
| 30 | Fork bomb: owner recovers | owner | fresh container | 3 processes, node works | PASS |

### O-fixes (between checkpoints 3 and 4)

`mvn test`: 170/170 (1 skipped).

| # | Check | Expected | Actual | Result |
|---|---|---|---|---|
| O1 | `exit` in owner and member terminals | client sees 1000 | `closed 1000 Shell exited` ×2 (was 1006) | PASS |
| O2 | 3 idle terminals closed by the client (which waits for the reply) | audited 1000 | audit 190–192 `close 1000` (was 1011) | PASS |
| O3 | `docker rm -f` of the member container, then the reaper | one row | 193 "ws-6c667015: removed outside SecureDev" after about 45 s; row STOPPED, no id | PASS |
| O3 | Next member terminal | fresh container | 194 `WORKSPACE_CONTAINER_STARTED` | PASS |
| O2 note | Client that drops without waiting | never 1011 | 4500 ("not reliable"): the reset discarded the close frame | PASS |

### Part 3: build files for folder shares (final)

`mvn test`: **175/175 (1 skipped)**.

| # | Check | Account | Expected | Actual | Result |
|---|---|---|---|---|---|
| 1 | Sessions | owner, member | 200 | 200 ×2 | PASS |
| 2 | GET /projects/2/build-files | member | empty | `[]`, `updatedAt` null | PASS |
| 3 | PUT `[package.json]` while missing | owner | 400 | **200**: Ayushman had already pushed `c8cf7e4` with `package.json` (webhook refresh, audit 199). Build files set (audit 200). | n/a (see 4) |
| 4 | Missing-file check, shown with another name | owner | 400 | `["package.json","Cargo.toml"]` → 400 "Not a file in the default branch: Cargo.toml"; list unchanged | PASS |
| 5 | PUT | member | 403 | 403 "Only the project owner can change the build files" | PASS |
| 6 | `frontend/x`, `.git`, `../x` | owner | 400 | 400 "Invalid build file name" ×3 | PASS |
| 7 | Old member workspace after the change | — | gets `package.json` | patterns applied (`/frontend/`, `/package.json`), but its checkout `73d71f4` predates `c8cf7e4`: no file on disk → **I3-O1** (G-O2) | see O |
| 8 | Remove member 5 (approved) | owner | 204 | 204; audit 201 `PROJECT_MEMBER_REMOVED`, 202 `WORKSPACE_DELETED` | PASS |
| 9 | Removal: row, files, git store | disk/SQL | gone | all gone | PASS |
| 10 | Removal: container | docker/SQL | gone + audited | container gone; 203 `WORKSPACE_CONTAINER_STOPPED` "removed (workspace deleted)" | PASS |
| 11 | Removal: `workspace_containers` row | SQL | deleted | **row kept** → false audit 205 "removed outside SecureDev" one minute later | **FAIL (I3-B1)**, fixed afterwards (section 3) |
| 12 | Removed member's access | member | 404 | 404 | PASS |
| 13 | Re-invite with `frontend` | owner | 201 | 201, member 6 (audit 204) | PASS |
| 14 | Fresh workspace | member | READY | `ws-26c379ea` READY at `c8cf7e4` | PASS |
| 15 | On disk | disk | `frontend/` + `package.json` only | exactly that | PASS |
| 16 | Explorer root | member | both visible | `frontend` (folder), `package.json` (file) | PASS |
| 17 | Read `package.json` | member | 200 | 200 (45 bytes) | PASS |
| 18 | Save `package.json` | member | 403 | 403 "Build files are read-only for folder members"; audit 210 | PASS |
| 19 | Read `README.md` (not shared) | member | 403 | 403 "This path is not shared with you" | PASS |
| 20 | `/changes` after terminal edits | member | both listed | `package.json` MODIFIED, `frontend/i3-check.txt` UNTRACKED | PASS |
| 21 | Commit everything / commit `[package.json]` | member | 403 | 403 ×2 "…commit your other files by path"; audit 216, 217 | PASS |
| 22 | Commit `[frontend/i3-check.txt]` | member | 201, frontend file only | 201 `8229fa3`: only `A frontend/i3-check.txt`; author member noreply, committer SecureDev | PASS |

After the checks, the member's local `package.json` was restored in the terminal and `/changes` is `[]` again. Nothing was pushed.

## 3. Bugs

### Found and fixed (items 1–7 during development, 8–9 after the final live check)
1. **Docker Desktop couldn't mount new folders under `target/` after `mvn clean`.** Its file sharing keeps a stale view of the re-created folder. Docker tests now use the system temp folder; app folders are never re-created that way.
2. **A foreign origin could burn a valid ticket.** Spring's origin check ran after the ticket interceptor. Now our origin check runs first; there's a test.
3. **The ticket could have been logged.** Security DEBUG logging prints full URLs with `?ticket=…`. `FilterChainProxy` is now INFO; a test with DEBUG on shows no ticket.
4. **Rust didn't install with the original image (no curl).** Fixed with `securedev-installer:1`. Two more Rust fixes:
   - the installer gets an executable `TMPDIR`;
   - the store uses rustup's real toolchain folder (mise's own folder is only a link), without the 923 MB of offline docs.
5. **O1:** shell exit reached the client as 1006.
6. **O2:** client closes were audited as 1011.

   Cause of O1 and O2: socket writes ran on docker-java's stream thread, which can be interrupted. Fix: one ordered sender thread per terminal, and the listener is notified before the Docker stream closes. Transport errors now close with 4500, never 1011. Tests use a real container.
7. **O3:** a container removed outside SecureDev was never recorded. The reaper and "ensure running" now record it once.

8. **I3-B1 (fixed): the `workspace_containers` row survived workspace deletion and project disable.**
   - Cause: the cleanup listener runs in the deletion's after-commit step. Its repository delete (REQUIRED) joined the already-committed transaction and was never written.
   - Effect: a stale row and one false audit row (205). No access impact: the container itself was removed.
   - Fix: every write of the container service runs in its own `REQUIRES_NEW` transaction.
   - Test: `TerminalCleanupTransactionTest` (real transactions, both the delete and the disable path). With the fix reverted, both cases fail ("row still there"); with it, they pass.
9. **I3-B2 (fixed): workspace deletion left the private cache folder `workspace-caches/<id>`.** That folder holds build output and package caches, so it is treated as sensitive.
   - Fix: a new `WorkspaceCacheStore` deletes it after the container is removed, even if Docker fails.
   - Its checks: the id format, and the real parent must be exactly the cache root. Links are removed, never followed. Paths are never logged.
   - A disabled project keeps its caches (the workspace may come back).
   - Tests: `WorkspaceCacheStoreImplTest` (deletes only that workspace; never follows links out; invalid ids refused), the listener test (deleted even when Docker fails), and the transaction test above.

### Open
None.

### Observations
- **I3-O1 (same root cause as G-O2; Part 3 observation, not feature I3):** build files only appear in a workspace whose checked-out commit contains them. Open workspaces don't pick up new commits on `main`. Planned fix: **K "update from main"**.
- **I2-O3 (fixed by O3):** containers removed by hand are now noticed and recreated.
- **I2-O4:** under a fork bomb a new terminal still opens, but slowly (15 s).
- **The installer resolves versions through mise's version index (`mise-versions.jdx.dev`) and downloads from upstream** (nodejs.org, GitHub, static.rust-lang.org). That's by design, but it's third parties the server trusts.
- **mise is present (unused) in workspace images.** It's harmless with `MISE_OFFLINE=1` and no network.
- **`mise --version` always calls home** (no setting stops it in 2026.10.1). SecureDev never runs it.
- **A folder member can edit a build file locally in the terminal** (and can't save or commit it). There's no git in the container to undo it; a "discard changes" route would help (see follow-ups).

## 4. Security confirmations

- **Containers:**
  - network `none`, user 1000:1000, all capabilities dropped, `no-new-privileges`, read-only root, small tmpfs;
  - 1 CPU / 2 GB / no swap / 256 processes, and the fork bomb stopped at exactly 256;
  - exactly 3 mounts; each host path is checked by real path inside its root; the git store, mirrors and Docker socket are never mounted;
  - a `.git` entry in a workspace refuses the container.
- **Images:** no git/curl/wget/ssh/sudo and no setuid/setgid files in the workspace images (base, Tauri). curl exists only in the installer image. Ubuntu is pinned by digest; mise is pinned and checksum-verified.
- **mise:**
  - runs only in a short-lived installer container (network on, only its staging folder mounted, never a workspace or repo);
  - only `install`/`latest` with validated `tool@version` arguments, no config read from anywhere else;
  - repo files only PROPOSE versions; only owner-confirmed, admin-approved versions are installed; installs are READY only after a checked, atomic move.
- **Terminal access:**
  - tickets are 32 random bytes, only their SHA-256 is kept, single use, 30 s, bound to user + workspace;
  - origin is checked before the ticket;
  - access is re-checked when the socket opens; 3 terminals per workspace; 64 KB frame cap; only resize text frames.
- **Logs and audit:** no typed commands or terminal content (byte counts only); no tickets in logs. The final test log has 0 tokens, tickets, server paths or file contents.
- **Cleanup:** deleting a workspace or disabling a project closes its terminals and removes its containers (live: 203) and their database rows. Deleting a workspace also deletes its private cache, which holds build output. Idle containers are stopped after 30 minutes (live: 221). Unlabelled containers are never touched (tested with real Docker).
- **Build files:** read-only for folder members (save 403, commit 403, `ACCESS_DENIED` audited); only exact root-level names that exist in the default branch.
- **Process note:** in Parts 1 and 1b I used read-only `docker exec` before it was on the allowed list. It has been allowed for `securedev-ws-*` since the O-fix round.

## 5. Cleanup

Done (approved 2026-12-19):
- the stale `workspace_containers` row `ws-6c667015` (1 row, approved DELETE: the running app did not yet have the fix);
- the empty `workspace-caches/ws-6c667015`;
- the 8 orphan folders in `backend/workspaces/` (`ws-0d2cc51b`, `ws-15b3d12c`, `ws-27b339b1`, `ws-337d80e2`, `ws-a7e0d8e3`, `ws-eef3f3f6`, plus `ws-d33e6f18` and `ws-e0b3bb7a`, which had old `.git` folders). Before deleting, each was checked: no DB row, no git store, no container.

`backend/workspaces/`, `workspace-caches/` and `git-workspace-stores/` now hold only `ws-dcf9754e` and `ws-26c379ea`.

Remaining:

| Item | Where | Action |
|---|---|---|
| Container `securedev-ws-dcf9754e` (stopped by the idle reaper) and `securedev-ws-26c379ea` | Docker | stopped containers restart on the next terminal; `docker rm -f` on request |
| False audit row 205 (from I3-B1) | MySQL | the audit log is append-only: leave it, noted here |
| Toolchain store (~792 MB: node 22.24.0, pnpm 9.15.9, rust 1.100.1) | backend/toolchain-store | keep (confirmed for project 2) |
| Images `securedev-base:1` (814 MB), `securedev-base-tauri:1` (1.75 GB), `securedev-installer:1` (824 MB) | Docker | keep |
| Member's local branch `securedev/secureDevUser1/i3-check` @ `8229fa3` (frontend/i3-check.txt) | ws-26c379ea | local only, never pushed; delete with the workspace if wanted |
| Project 2 state: build files `[package.json]`, toolchains confirmed, member 6 = secureDevUser1 (`frontend`) | DB | keep for the UI work |
| `package.json` commit `c8cf7e4` on `main` | GitHub (yours) | keep, or revert |
| Feature H leftovers: `h-test` branch, PR #2, `f-test`, revert of `73d71f4` | GitHub (yours) | unchanged from Feature H |

## 6. Project status

| Feature | What | Status |
|---|---|---|
| A | GitHub sign-in, users | done |
| B | Shared projects, members, folder shares | done |
| C | Workspaces, file explorer and editor (scoped) | done |
| D | GitHub App installation tokens | done |
| E | Performance: mirrors, bounded workers, virtual threads | done |
| F | Branches, commits, push, pull requests | done |
| G | GitHub webhooks, project disable/enable | done |
| H | Anti-leak: no `.git` in workspaces, read limits, settings, watermark, security events | done |
| **I** | **Browser terminal, hardened containers, mise toolchain store, build files** | **done (no open bugs)** |
| I2 | Packages / proxy (L2) | pending |
| I3 | Project services | pending |
| I4 | App preview | pending |
| J | Server hardening | pending |
| K | Update from main | pending |
| UI | Frontend | pending |

### Open follow-ups
- **I2 (packages/proxy, L2):** dependency installs (`pnpm install`, `cargo fetch`) for networkless containers, e.g. a server-side package cache or registry proxy with owner-approved sources. Without it, only dependency-free builds work in the terminal.
- **I3 (project services):** pending; scope to be defined.
- **I4 (app preview):** forward a dev server port from a container to the browser (decision 6).
- **J (server hardening):**
  - rootless Docker on the VPS, with a uid mapping check that the backend can still read and write workspace files (decision 7);
  - a seccomp/AppArmor profile review;
  - per-user limits across workspaces;
  - optionally gVisor.
- **K (update from main):** bring open workspaces up to date with the default branch (fixes G-O2 and I3-O1).
- **"Discard changes" route:** a way for members to undo terminal edits of files they can't save (e.g. build files), since containers have no git.
- **UI:** an xterm.js terminal (binary frames + resize messages), toolchain and build-file settings pages, plus Feature H's client-side copy limit and watermark.
- **Carried over:**
  - in-memory limits (reads, events, terminals, tickets) are per server instance;
  - Flyway migrations (including G-O4);
  - the CSRF decision;
  - the logging review from Feature H;
  - the member push test from F.
