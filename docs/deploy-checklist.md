# Deploy checklist (Linux VPS, production)

Everything here can only be proven on the real server. SecureDev re-checks what it can at every start in production
(`SECUREDEV_ENV=production`): each result is logged as `Production check <name>: PASS|WARN|FAIL - <reason>`; a
**FAIL** stops the start ("Production start-up checks failed: <names>"), a **WARN** is logged and the start continues. Development (no `SECUREDEV_ENV`, or `development`) runs none of these checks.

Assumed: Ubuntu 24.04 LTS (x86_64 or arm64), a user `securedev`, SecureDev in `/opt/securedev`.

## 1. J1 — Server safety

### 1.1 The `securedev` user (non-root)
```sh
sudo adduser --system --group --home /opt/securedev --shell /usr/sbin/nologin securedev
sudo mkdir -p /opt/securedev/backend /var/log/securedev
sudo chown -R securedev:securedev /opt/securedev /var/log/securedev
sudo chmod 750 /opt/securedev /opt/securedev/backend /var/log/securedev
sudo loginctl enable-linger securedev          # its rootless Docker keeps running without a login
```
Copy the jar to `/opt/securedev/backend/securedev-backend.jar` and `.env` to `/opt/securedev/backend/.env`
(`chmod 600`, owner `securedev`). Data folders (`workspaces/`, `data/`, `toolchain-store/`, `package-store/`,
`preview-gateway/`) live under `/opt/securedev/backend` and are the only places the backend writes besides its logs.

Start-up check `process-user`: FAIL when the backend runs as root.

### 1.2 Rootless Docker for `securedev`
```sh
sudo apt-get install -y uidmap dbus-user-session acl docker-ce-rootless-extras
grep '^securedev:' /etc/subuid /etc/subgid     # one range of 65536 each; add one if missing:
sudo usermod --add-subuids 231072-296607 --add-subgids 231072-296607 securedev
sudo -iu securedev dockerd-rootless-setuptool.sh install
sudo -iu securedev systemctl --user enable --now docker
sudo -iu securedev docker info --format '{{json .SecurityOptions}}'    # must contain "name=rootless"
```
Put `deploy/docker/daemon.json` (repo) into `/opt/securedev/.config/docker/daemon.json` (rootless daemon's config),
then `sudo -iu securedev systemctl --user restart docker`.

Start-up checks:
- `docker-confinement` (first line): FAIL unless Docker reports `name=rootless`.
- `rootless-folder-access` (one line per data folder): SecureDev reads `/etc/subuid`, computes the host uids its containers write as
  (container uid N → subuid start + N − 1: dev 1000, services 999, gateways 101, Verdaccio 10001), grants them and
  the backend user access with POSIX ACLs (`setfacl`, once recursively, marker `.securedev-acl`), then proves it:
  a probe container writes a file, its owner must be the mapped uid, and the backend must be able to append to it.
  FAIL when the `acl` package is missing or the filesystem has no ACLs (ext4/xfs have them by default).

Manual proof once after setup:
```sh
sudo -iu securedev getfacl /opt/securedev/backend/workspaces | grep -E 'user:|mask'
```

### 1.3 seccomp and AppArmor
Docker's default seccomp profile is used (reviewed: it blocks `mount`, `ptrace` of other processes, kernel keyring,
`bpf`, `userfaultfd`, `unshare` of new namespaces, … — nothing workspaces, services or gateways need). No stricter
profile is shipped: one would have to be proven against every toolchain (node, cargo, Maven, Tauri builds) first, which
is a J follow-up. A custom one can be set with `SECUREDEV_SECCOMP_PROFILE=/path/profile.json`; it is then applied to
workspace, service and gateway containers (tested: a profile denying `mkdir` really reaches the containers).

AppArmor: `docker-default` (Docker loads it), configurable with `SECUREDEV_APPARMOR_PROFILE`.
```sh
sudo aa-status | grep docker-default           # "docker-default" must be listed in enforce mode
```
Rootless Docker cannot load AppArmor profiles itself; on Ubuntu 24.04 also allow rootlesskit:
```sh
sudo tee /etc/apparmor.d/home.securedev.bin.rootlesskit >/dev/null <<'AA'
abi <abi/4.0>,
include <tunables/global>
"/usr/bin/rootlesskit" flags=(unconfined) {
  userns,
  include if exists <local/usr.bin.rootlesskit>
}
AA
sudo systemctl restart apparmor
```
Start-up check `docker-confinement` (further lines): Docker reports seccomp (and AppArmor unless
`securedev.deployment.require-app-armor=false`), and a probe container shows `Seccomp: 2` and
`docker-default (enforce)` from inside. FAIL otherwise.

### 1.4 Docker address pools
`deploy/docker/daemon.json` gives `10.210.0.0/16` in /24 networks = 256 networks (~50 workspaces with services need
about 50 + 50 + 4). Pick a base that does not clash with the VPS provider's private network (`ip route`).

Start-up check `address-pools` (WARN): fewer than `securedev.deployment.min-workspace-networks` (64) networks.

### 1.5 File helper on the server's kernel (C2-G5)
Start-up check `file-helper-kernel`: runs `securedev-files self-test` (openat2 + renameat2) in a probe container.
On failure (WARN, kernel older than 5.6) every file operation answers the existing 503 at once; everything else
works. Manual proof:
```sh
sudo -iu securedev docker run --rm --network none securedev-base:1 /usr/local/bin/securedev-files self-test; echo $?   # 0
uname -r                                                                                                            # ≥ 5.6
```

### 1.6 Adopting unlabelled containers
`application-production.properties` sets `securedev.instance.adopt-unlabelled=false`.
Start-up check `adopt-unlabelled`: FAIL when it is on.

### 1.7 Per-user limits
`securedev.limits.max-running-workspaces-per-user=3` (starting a 4th answers 429 "You have too many workspaces
running…"), `securedev.limits.max-terminals-per-user=6` across all workspaces (the WebSocket closes with
"Too many terminals open in your workspaces"). Adjust in `.env` if needed.

### 1.8 Installer egress
Production sets `securedev.installer-egress.restricted=true`: the toolchain installer runs on the internal network
`securedev-installer-egress-<instance>` and reaches only the allow-listed hosts (`securedev.installer-egress.allowed-hosts`)
through the package gateway (TLS passed through, nothing decrypted). Start-up check `installer-egress` (WARN when off).
Manual proof after the first start:
```sh
sudo -iu securedev docker network inspect securedev-installer-egress-prod --format '{{.Internal}}'   # true
```

### 1.9 The systemd unit
```sh
sudo cp deploy/systemd/securedev-backend.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now securedev-backend
journalctl -u securedev-backend -b | grep -E 'Production check|start-up checks'
systemd-analyze security securedev-backend | tail -1        # expect "OK" or better
```

## 2. J2 — Web and TLS

### 2.1 Domains
- App: e.g. `app.example.com` (A/AAAA record to the VPS).
- Previews: a **different registrable domain**, e.g. `example-preview.net`, with a wildcard record
  `*.example-preview.net` → the VPS. SecureDev compares the last two labels and refuses to start when they match
  (also for two-label public suffixes such as `.co.uk`: pick a preview domain with another ending).

### 2.2 Caddy (reverse proxy, HTTPS, HTTP → HTTPS, HSTS)
The wildcard certificate needs the ACME DNS challenge, so Caddy is built with your DNS provider's module:
```sh
sudo apt-get install -y golang-go
# Pin the current releases (https://github.com/caddyserver/caddy/releases, .../xcaddy/releases):
go install github.com/caddyserver/xcaddy/cmd/xcaddy@v<xcaddy-version>
~/go/bin/xcaddy build v<caddy-version> --with github.com/caddy-dns/cloudflare
sudo install -m 755 caddy /usr/bin/caddy && caddy version
```
(Install Caddy's official package first for its systemd unit and user, then replace the binary.)
Copy `deploy/caddy/Caddyfile` to `/etc/caddy/Caddyfile`, replace the two example domains and the email, put the
DNS token in `/etc/caddy/caddy.env` (`CLOUDFLARE_API_TOKEN=...`, `chmod 600`, owner `caddy`) and add
`EnvironmentFile=/etc/caddy/caddy.env` with `sudo systemctl edit caddy`. Then:
```sh
caddy validate --config /etc/caddy/Caddyfile
sudo systemctl restart caddy
curl -sI http://app.example.com/ | head -3                     # 308 → https://app.example.com/
curl -sI https://app.example.com/ | grep -iE 'strict-transport|content-security|x-content-type|referrer'
curl -sI https://app.example.com/api/v1/auth/csrf | grep -iE 'set-cookie: XSRF-TOKEN.*Secure'
curl -sI https://x.example-preview.net/ | head -1              # a valid certificate (404 page from SecureDev)
```
Frontend: `cd frontend && npm ci && npm run build`, copy `dist/` to `/opt/securedev/frontend/dist`.
Firewall: only 22, 80, 443 open (`sudo ufw allow OpenSSH && sudo ufw allow 80,443/tcp && sudo ufw enable`).

### 2.3 Backend settings (`.env`)
```
SECUREDEV_ENV=production
SECUREDEV_FRONTEND_BASE_URL=https://app.example.com
SECUREDEV_FRONTEND_ORIGIN=https://app.example.com
SECUREDEV_PREVIEW_HOST_SUFFIX=example-preview.net
SECUREDEV_INSTANCE_ID=prod
```
`application-production.properties` then sets: listening on 127.0.0.1 only (app and previews), Secure cookies,
the `__Host-securedev_preview` cookie, https previews on 443, trusted proxies `127.0.0.1,::1`, CORS and the
terminal origin = the app's origin only.

Start-up check `web` (all FAIL): cookies not Secure; the app URL or any CORS/terminal origin not an exact https
origin; no trusted proxy; a listener not on 127.0.0.1; previews not https, without the Secure cookie or under the
app's domain; `GITHUB_WEBHOOK_SECRET` shorter than 20 characters or `SECUREDEV_INSTANCE_ID` still `local`; a user
store with a generated password.

### 2.4 Fonts (go-live item: done 24 Dec)
- [x] No external font or CDN: Inter (400/500/600/700) and JetBrains Mono (400/500/600), latin + latin-ext, woff2,
  bundled from the pinned `@fontsource` packages; the Caddy CSP has `font-src 'self'` and `style-src` without Google.
  `npm run build` fails when the bundle names a font/CDN host or loads anything from another host
  (`frontend/scripts/check-build-assets.mjs`).

### 2.5 Browser checks after the first deploy
- The editor (Monaco with its workers), the terminal (xterm, WebSocket) and fonts load with no CSP errors in the
  console (TypeScript's worker may need `'unsafe-eval'` for some features: if the console reports it, it is a J
  follow-up, not a reason to loosen the page's own `script-src`).
- Sign-in rate limits count per client, not per proxy: from one network, more than 20 sign-in attempts in a minute get 429;
  a second network (phone hotspot) can still sign in at the same time. (Audits record no addresses.)

## 3. J4 — Logs and backups

### 3.1 Log files
Production writes three files of JSON lines to `/var/log/securedev` (`SECUREDEV_LOG_DIR`), nothing to stdout:

| File | What | Rolled | Kept |
|---|---|---|---|
| `application.log` | everything from INFO (not security events) | daily + at 50 MB, gzipped | 30 days, 2 GB max |
| `error.log` | WARN and ERROR | daily + at 50 MB | 30 days, 500 MB max |
| `security.log` | sign-ins, failures, lockouts, codes, password and session changes, access refusals, anti-leak, preview, webhook rejections, test-gate bypasses, role/member changes — event type and ids only | daily + at 50 MB | 90 days, 1 GB max |

The driver's SQL error text is never written (it can contain row values). Audit rows are kept 400 days
(`securedev.audit.retention`), alerts 90 days, package request rows 30 days. At most 5 rejected-webhook audit rows a
minute; the rest become one count row.

Leak check after the first start and after a day of use (every count must be 0):
```sh
cd /var/log/securedev
for pattern in 'ghs_' 'ghp_' 'ghu_' 'BEGIN .*PRIVATE' 'SDSESSION=' 'XSRF-TOKEN=' 'Bearer ' 'ticket=' \
               'securedev_preview=' 'password' 'X-SecureDev-Preview-Key'; do
  printf '%-26s %s\n' "$pattern" "$(zcat -f *.log* | grep -ci -- "$pattern")"
done
```
(`password` may match fixed texts such as "password changed"; read those lines, they must hold no value.)

### 3.2 Backups (database + git data, encrypted with age)
On your own computer (never on the server), create the key pair and keep the private key in your password manager
plus a printed copy:
```sh
age-keygen -o securedev-backup-key.txt          # prints "Public key: age1..."
```
On the server:
```sh
sudo apt-get install -y age mysql-client
sudo mkdir -p /etc/securedev /var/backups/securedev && sudo chmod 700 /etc/securedev /var/backups/securedev
echo 'age1...your public key...' | sudo tee /etc/securedev/backup-recipients.txt
sudo cp deploy/backup/backup.env.example /etc/securedev/backup.env && sudo chmod 600 /etc/securedev/backup.env
# MySQL backup user (edit the password first): SELECT, SHOW VIEW, TRIGGER on secureDev + SHOW_ROUTINE only
sudo mysql < deploy/backup/mysql-backup-user.sql
sudo tee /etc/securedev/mysql-backup.cnf >/dev/null <<'CNF'
[client]
user=securedev_backup
password=<the password from mysql-backup-user.sql>
CNF
sudo chmod 600 /etc/securedev/mysql-backup.cnf
sudo mkdir -p /opt/securedev/deploy && sudo cp -r deploy/backup /opt/securedev/deploy/
sudo cp deploy/backup/securedev-backup.{service,timer} /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now securedev-backup.timer
sudo systemctl start securedev-backup.service && journalctl -u securedev-backup -n 5    # "wrote securedev-..."
```
Off-site copy (e.g. a storage box or S3-compatible bucket; the files are already encrypted):
```sh
# /etc/cron.d/securedev-backup-copy
45 3 * * * root rclone copy /var/backups/securedev remote:securedev-backups --max-age 48h
```
Also keep `backend/.env` (above all `SECUREDEV_TOTP_KEY`: without it no authenticator works after a restore) in the
password manager. It is not in the backups.

### 3.3 Restore drill (after setup, then every quarter)
The automated version runs in the test suite (`BackupRestoreDrillTest`: scratch MySQL, the real schema, the backup
user's grants, restore, every table compared). On the server, with real age:
```sh
# On your computer: fetch one backup set (3 files) and restore it into a scratch MySQL
docker run -d --name securedev-restore-drill -e MYSQL_ROOT_PASSWORD=drill -p 127.0.0.1:3307:3306 \
  mysql@sha256:625f74ddf93652d9d0f8d4ea7d741b9189554a5e96d27bb770abd0902d89c6e3
printf '[client]\nhost=127.0.0.1\nport=3307\nuser=root\npassword=drill\n' > drill.cnf
mysql --defaults-extra-file=drill.cnf -e "CREATE DATABASE secureDev CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
deploy/backup/securedev-restore.sh ./backups <stamp> securedev-backup-key.txt drill.cnf secureDev ./drill-data
# Start the backend against it (SECUREDEV_DB_URL=jdbc:mysql://127.0.0.1:3307/secureDev, the .env from the password
# manager), sign in, open a workspace; then remove the container and the files.
docker rm -f securedev-restore-drill && rm -rf drill.cnf drill-data
```

## 4. J5 — Limits, cleanup, images

### 4.1 Disk limits
SecureDev measures every 10 minutes (`du`): per workspace (work tree + cache) `securedev.disk.workspace-limit`
(10 GB) and per service data folder `securedev.disk.service-data-limit` (2 GB). At 80 % the workspace's user gets an
alert; over the limit saving and creating files and setup re-runs answer **507** "This workspace is over its disk
limit…", and a stopped service is not started again (a running one keeps running). Writes from the terminal are not
stopped by this: for a hard cap, put `/opt/securedev/backend/data` on its own XFS filesystem with project quotas:
```sh
# once, on a dedicated volume (e.g. /dev/sdb):
sudo mkfs.xfs /dev/sdb && echo '/dev/sdb /opt/securedev/backend/data xfs defaults,prjquota 0 2' | sudo tee -a /etc/fstab
sudo mount /opt/securedev/backend/data && df -h /opt/securedev/backend/data
```
(Per-workspace project quotas need one `xfs_quota project` entry per workspace folder: a J follow-up, not automated.)
Host disk alarm (all of SecureDev): `df -h /opt/securedev /var/lib /var/log` weekly, or the provider's disk alert at 80 %.

### 4.2 Cleanup jobs (all automatic)
| What | Rule | When |
|---|---|---|
| Toolchain store | versions unused 30 days (`ToolchainStoreCleaner`) | daily 03:30 |
| Alerts / audit / package request rows | 90 days / 400 days / 30 days | daily 03:45 / 03:50 / every minute |
| crates + Maven caches | nginx `max_size` (`GATEWAY_*_CACHE_MAX_SIZE`) | continuous |
| npm cache (Verdaccio) | over `securedev.packages.npm-cache-max-size` (10 GB): least recently written packages deleted down to 80 % | daily 04:10 |
| Old SecureDev image builds | untagged images labelled `securedev.image`, unused | daily 04:20 |
| One-shot containers (installer, tests, probes) | removed when they end | always |
| Workspace containers | stopped when idle; removed with the workspace | — |

### 4.3 Image scan
Before go-live and after every rebuild: `docker/scan-images.sh` (exit 1 = a CRITICAL finding with a fix).

**Status 24 Dec: met** — every image has 0 fixable CRITICAL (gateways rebuilt with the pinned package layer below;
`docs/image-scan.md`). Re-scan again right before go-live.

**Go-live rule (decided 24 Dec): 0 fixable CRITICAL findings.** Re-scan right before go-live. If the gateways'
upstream base (`nginxinc/nginx-unprivileged:stable-alpine`) still has not been fixed then, add to both gateway
Dockerfiles, before `USER`, an upgrade of exactly the flagged packages to their fixed versions, pinned (versions from
the scan report, e.g. `RUN apk add --no-cache 'nginx=1.30.7-r0' 'brotli-libs=1.2.1-r0'`), rebuild, run the offline
check, re-scan: go-live only at 0. Remove those lines again once upstream ships the fix.
Results and open decisions: `docs/image-scan.md`; monthly rebuild steps: `docker/README.md`.

## 5. J3 — Redis

`securedev-redis`: the pinned image `redis@sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669`
(7.4.12), user `securedev` with a password, the default user off, `-@dangerous` (no KEYS/FLUSHALL/CONFIG/DEBUG…),
nothing on disk (losing Redis = sign in again, limits start over; MySQL holds everything durable), `maxmemory` with
`volatile-ttl`. Start-up check `shared-state` (FAIL): store not `redis`, password shorter than 20 characters, or
Redis not answering.

**Connection (decided 24 Dec): published on 127.0.0.1 only, password + ACL, plus a firewall rule.** Under rootless
Docker the host cannot reach container networks, so the port is bound to the host's loopback only (nothing off the
machine can connect), and the firewall refuses 6379 from outside as a second layer. Run as the `securedev` user:
```sh
sudo -iu securedev bash -c '
  SECUREDEV_REDIS_PASSWORD="$(openssl rand -base64 30 | tr -d "/+=")"
  printf "SECUREDEV_REDIS_PASSWORD=%s\n" "$SECUREDEV_REDIS_PASSWORD" >> /opt/securedev/backend/.env
  docker run -d --name securedev-redis --label managed-by=securedev --restart unless-stopped \
    --user 999:999 --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 512m \
    -p 127.0.0.1:6379:6379 \
    redis@sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669 \
    redis-server --user default off --user securedev on ">$SECUREDEV_REDIS_PASSWORD" "~*" "&*" +@all -@dangerous +info \
    --save "" --appendonly no --maxmemory 400mb --maxmemory-policy volatile-ttl'
sudo ufw deny 6379/tcp                                   # second layer: never from outside
sudo ss -ltnp | grep ':6379'                             # must show 127.0.0.1:6379 only, never 0.0.0.0 or [::]
nc -zv -w 3 <the server's public IP> 6379                # from your computer: must fail (refused / timed out)
```
