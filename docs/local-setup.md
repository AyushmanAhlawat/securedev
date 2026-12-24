# Running SecureDev locally

Step by step, from an empty machine to the first sign-up. `scripts/setup.sh` does steps 1–4 and 6 for you (see
[README.md](../README.md)); this page is what it does, by hand. Nothing secret is in this repository: your own values go
into `backend/.env` (ignored by git), using `backend/.env.example` as the template.

## 1. Prerequisites

| Tool | Version | Check |
|---|---|---|
| Java (JDK) | 21 | `java -version` |
| Maven | 3.9.16 through `backend/mvnw` (nothing to install) | `cd backend && ./mvnw -v` |
| Node.js | 22.18.0 (`.nvmrc`; at least 22.12) | `node --version` |
| Docker | Docker Desktop (macOS) or Docker Engine rootless (Linux), running | `docker info` |
| MySQL | 26.7 | `mysql --version` |
| ngrok | any (only for GitHub webhooks) | `ngrok version` |

Install commands for macOS and Linux: README.md → Prerequisites. `scripts/doctor.sh` checks all of it (read-only).

## 2. Database

Create an empty database and a user; Flyway creates every table on the first start. The account is for
`127.0.0.1`, because the app connects over TCP. An account for `'localhost'` does not match a TCP connection when MySQL
runs with `skip-name-resolve`.

```sql
CREATE DATABASE secureDev CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'securedev'@'127.0.0.1' IDENTIFIED BY '<choose-a-password>';
GRANT ALL PRIVILEGES ON secureDev.* TO 'securedev'@'127.0.0.1';
```

The `.env` values are `SECUREDEV_DB_URL=jdbc:mysql://127.0.0.1:3306/secureDev`, plus the user name and password. The
database name is case-sensitive on Linux.

## 3. Docker images

Build the six SecureDev images once (workspace base, Tauri base, installer, package gateway, npm proxy, preview
gateway): `scripts/build-images.sh` builds the missing ones and checks each offline. The commands it runs are in
`docker/README.md` → Build.

## 4. Mail (Mailpit)

Sign-up codes, invites and password resets go to a local Mailpit, so nothing leaves your machine:

```sh
docker run -d --name securedev-mailpit --label managed-by=securedev --restart unless-stopped \
  --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 128m \
  -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 \
  axllent/mailpit@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721
```

`--tmpfs /tmp` is needed: Mailpit keeps its mail database in `/tmp`, and with a read-only root and no tmpfs it restarts
in a loop. Read the mail at **http://127.0.0.1:8025**. Use 127.0.0.1, not localhost, in case another Mailpit runs on
your machine.

## 4b. Redis (sessions, rate limits, tickets)

Since J3 the backend keeps these in Redis, so a backend restart keeps you signed in:
- sessions
- sign-in limits
- MFA, terminal and preview tickets
- pending default-branch updates

Start Redis once with these settings:
- the same pinned image as the project service
- a password for the user `securedev`, and the default user off
- nothing written to disk
- a local port only

Redis gets only the password's SHA-256 (the ACL `#<hash>` form), so even `docker inspect` doesn't show the password:

```sh
SECUREDEV_REDIS_PASSWORD="$(head -c 48 /dev/urandom | base64 | tr -d '/+=\n' | cut -c1-40)"
printf 'SECUREDEV_REDIS_PASSWORD=%s\n' "$SECUREDEV_REDIS_PASSWORD" >> backend/.env   # never printed
REDIS_HASH="$(printf %s "$SECUREDEV_REDIS_PASSWORD" | shasum -a 256 | cut -d' ' -f1)"     # Linux: sha256sum
docker run -d --name securedev-redis --label managed-by=securedev --restart unless-stopped \
  --user 999:999 --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 256m \
  -p 127.0.0.1:6390:6379 \
  redis@sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669 \
  redis-server --user default off --user securedev on "#$REDIS_HASH" '~*' '&*' +@all -@dangerous +info \
  --save '' --appendonly no --maxmemory 200mb --maxmemory-policy volatile-ttl
unset SECUREDEV_REDIS_PASSWORD REDIS_HASH
```

Why these choices:
- **`--user 999:999`:** without it, the image's entrypoint starts as root and switches users, which `--cap-drop ALL`
  forbids (`setpriv: setresuid failed`, exit 127, restart loop).
- **Port 6390, not 6379** (`SECUREDEV_REDIS_PORT=6390` is in the template): a Mac often already has a Redis on 6379
  (Homebrew, other projects), and SecureDev must never put its sessions into a Redis without a password.
- **Keys:** every key starts with `sd:<instance id>:` and expires.

Without Redis, every request that needs a session or a limit fails with 503 ("cannot reach its session store").
`SECUREDEV_STATE_STORE=memory` in `backend/.env` runs without Redis: one process, and all of it is lost on a restart.

## 5. The GitHub App

Each collaborator creates their own App. The backend does not start without its values.

On github.com, go to your avatar → **Settings → Developer settings → GitHub Apps → New GitHub App**:

| Setting | Value |
|---|---|
| Homepage URL | `http://localhost:5173` |
| Callback URL | `http://localhost:8080/api/v1/github/callback` (also `GITHUB_REDIRECT_URI`) |
| Request user authorization (OAuth) during installation | **off** |
| Expire user authorization tokens | on |
| Setup URL | `http://localhost:5173/onboarding/github/done?result=installed` |
| Redirect on update | **on** |
| Webhook | Active. URL: `https://<your-ngrok-host>/api/v1/github/webhooks`. Secret: the `GITHUB_WEBHOOK_SECRET` from `backend/.env`. |
| Repository permissions | Contents: Read and write · Pull requests: Read and write · Metadata: Read-only |
| Organization permissions | **Members: Read-only** (needed to check organization owners) |
| Subscribe to events | Installation, Installation repositories, Push |
| Where can this App be installed? | **Only on this account** is enough for your own account. To test with other GitHub accounts: **Any account**, then Advanced → **Make public** (otherwise they get a 404). |

After creating it:
- Note the **App ID** and the **Client ID** (starts with `Iv`).
- Generate a **client secret**.
- Generate a **private key**. Save the `.pem` file outside the repository and `chmod 600` it.

Webhooks need a public address while you develop. Run `ngrok http 8080`, then put its https address in the App's
Webhook URL.

## 6. Settings

`scripts/setup.sh` creates `backend/.env` from `backend/.env.example` (mode 600, never overwritten) and fills the local
secrets. By hand:

```sh
(umask 077 && cp backend/.env.example backend/.env)
```

Fill in `backend/.env`: each line says where its value comes from. Generate `SECUREDEV_TOTP_KEY` with
`openssl rand -base64 32`.

The frontend needs no settings. `frontend/.env.example` lists the optional ones. They are public, so never put a secret
there.

## 7. Start

```sh
scripts/dev.sh start                          # or by hand, each in its own terminal:
cd backend && ./mvnw spring-boot:run          # http://localhost:8080
cd frontend && npm ci && npm run dev          # http://localhost:5173
```

## 8. First sign-up

1. Open http://localhost:5173 → **Get started** → name, email, password.
2. Enter the code from Mailpit, then your company details.
3. Add SecureDev to an authenticator app, confirm a code, keep the recovery codes.
4. **Connect GitHub** (install the App on your account or organization), choose a repository → **Home**.

## Tests

Tests build into their own folder, never `backend/target`, which a running backend uses:

```sh
cd backend && ./mvnw test -Dsecuredev.build.dir=target-test -DexcludedGroups=network   # everything but the tests that need npm/crates.io
cd backend && ./mvnw test -Dsecuredev.build.dir=target-test -Dgroups=network           # those, when the internet is fine
cd frontend && npm run lint && npm test && npm run build
```

### Local test inputs (`backend/.local-test-data/`, git-ignored)

`LiveBaselineMigrationMysqlTest` needs the database as it was before Feature O: no Flyway history, V1 only marked, V2
onwards run. The live database has moved past that point, so the input is rebuilt from `V1__baseline.sql`, which was
written from that schema:

1. Apply V1 alone in a throwaway `securedev-mysql-migtest` container: MySQL 26.7.0, with a database created with
   `CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci` like the live one.
2. Write each table's `SHOW CREATE TABLE` to `backend/.local-test-data/live-baseline-schema.sql`, with the statements
   separated by a line containing `;`.
3. Run the test with `-Dsecuredev.test.live-schema=.local-test-data/live-baseline-schema.sql`, plus the scratch
   database's `-Dsecuredev.test.mysql-url`, `-user` and `-password`.

The folder survives restarts and is never committed.
