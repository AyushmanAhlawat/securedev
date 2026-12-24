# Running SecureDev locally

Step by step, from an empty machine to the first sign-up. Nothing secret is in this repository: your own values go
into `backend/.env` (ignored by git), using `backend/.env.example` as the template.

## 1. Prerequisites

| Tool | Version | Check |
|---|---|---|
| Java (JDK) | 21 | `java -version` |
| Maven | 3.9+ (or use `backend/mvnw`) | `mvn -version` |
| Node.js | 22+ | `node --version` |
| Docker Desktop | running | `docker info` |
| MySQL | 8+ | `mysql --version` |
| ngrok | any (only for GitHub webhooks) | `ngrok version` |

## 2. Database

Create an empty database and a user; Flyway creates every table on the first start.

```sql
CREATE DATABASE securedev CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE USER 'securedev'@'localhost' IDENTIFIED BY '<choose-a-password>';
GRANT ALL PRIVILEGES ON securedev.* TO 'securedev'@'localhost';
```

## 3. Docker images

Build the SecureDev images once (workspaces, file helper, package gateway): see `docker/README.md` → Build.

## 4. Mail (Mailpit)

Sign-up codes, invites and password resets go to a local Mailpit (nothing leaves your machine):

```sh
docker run -d --name securedev-mailpit --label managed-by=securedev --read-only --cap-drop ALL \
  -p 127.0.0.1:1025:1025 -p 127.0.0.1:8025:8025 axllent/mailpit
```

Read the mail at **http://127.0.0.1:8025** (use 127.0.0.1, not localhost, if another Mailpit runs on your Mac).

## 4b. Redis (sessions, rate limits, tickets)

Since J3 the backend keeps sessions, sign-in limits, MFA/terminal/preview tickets and pending default-branch
updates in Redis, so a backend restart keeps you signed in. Start it once (the same pinned image as the project
service, a password for the user `securedev`, the default user off, nothing written to disk, local port only):
```sh
SECUREDEV_REDIS_PASSWORD="$(openssl rand -base64 30 | tr -d '/+=')"
printf 'SECUREDEV_REDIS_PASSWORD=%s\nSECUREDEV_REDIS_PORT=6390\n' "$SECUREDEV_REDIS_PASSWORD" >> backend/.env   # never printed
docker run -d --name securedev-redis --label managed-by=securedev --restart unless-stopped \
  --user 999:999 --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 256m \
  -p 127.0.0.1:6390:6379 \
  redis@sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669 \
  redis-server --user default off --user securedev on ">$SECUREDEV_REDIS_PASSWORD" '~*' '&*' +@all -@dangerous +info \
  --save '' --appendonly no --maxmemory 200mb --maxmemory-policy volatile-ttl
unset SECUREDEV_REDIS_PASSWORD
```
`--user 999:999`: the image's entrypoint would otherwise start as root and switch users, which `--cap-drop ALL`
forbids (`setpriv: setresuid failed`, exit 127, restart loop). Port 6390, not 6379: a Mac often already has a Redis on 6379 (Homebrew, other projects), and SecureDev must never
put its sessions into a Redis without a password. Every key starts with `sd:<instance id>:` and expires. Without Redis, every request that needs a session or a limit
fails (500);
`SECUREDEV_STATE_STORE=memory` in `backend/.env` runs without it (one process, all of it lost on restart).

## 5. The GitHub App

On github.com → your avatar → **Settings → Developer settings → GitHub Apps → New GitHub App**:

| Setting | Value |
|---|---|
| Homepage URL | `http://localhost:5173` |
| Callback URL | `http://localhost:8080/api/v1/github/callback` (also `GITHUB_REDIRECT_URI`) |
| Request user authorization (OAuth) during installation | **off** |
| Expire user authorization tokens | on |
| Setup URL | `http://localhost:5173/onboarding/github/done?result=installed` |
| Redirect on update | **on** |
| Webhook | active; URL `https://<your-ngrok-host>/api/v1/github/webhooks`; a long random **Webhook secret** |
| Repository permissions | Contents: Read and write · Pull requests: Read and write · Metadata: Read-only |
| Organization permissions | **Members: Read-only** (needed to check organization owners) |
| Subscribe to events | Installation, Installation repositories, Push |
| Where can this App be installed? | **Any account**, then Advanced → **Make public** (otherwise other accounts get a 404) |

After creating it: note the **App ID**, the **Client ID** (starts with `Iv`), generate a **client secret** and a
**private key** (save the `.pem` file outside the repository).

Webhooks need a public address while you develop: `ngrok http 8080`, then put its https address in the App's
Webhook URL.

## 6. Settings

```sh
cp backend/.env.example backend/.env
```

Fill in `backend/.env` (each line says where its value comes from). Generate the key with
`openssl rand -base64 32` for `SECUREDEV_TOTP_KEY`. The frontend needs no settings; `frontend/.env.example` lists the
optional ones (they are public: never put a secret there).

## 7. Start

```sh
cd backend && ./mvnw spring-boot:run      # http://localhost:8080
cd frontend && npm install && npm run dev # http://localhost:5173
```

## 8. First sign-up

1. Open http://localhost:5173 → **Get started** → name, email, password.
2. Enter the code from Mailpit, then your company details.
3. Add SecureDev to an authenticator app, confirm a code, keep the recovery codes.
4. **Connect GitHub** (install the App on your account or organization), choose a repository → **Home**.

## Tests

```sh
cd backend && ./mvnw test -DexcludedGroups=network   # everything but the tests that need npm/crates.io
cd backend && ./mvnw test -Dgroups=network           # those, when the internet is fine
cd frontend && npm run lint && npm test && npm run build
```

### Local test inputs (`backend/.local-test-data/`, git-ignored)

`LiveBaselineMigrationMysqlTest` needs the database as it was before Feature O (no Flyway history; V1 is only marked,
V2 onwards run). The live database has moved past that point, so the input is rebuilt from `V1__baseline.sql`, which
was written from that schema: apply V1 alone in a throwaway `securedev-mysql-migtest` container (MySQL 26.7.0, a
database created with `CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci` like the live one), then write each table's
`SHOW CREATE TABLE` to `backend/.local-test-data/live-baseline-schema.sql`, statements separated by a line with `;`.
Run the test with `-Dsecuredev.test.live-schema=.local-test-data/live-baseline-schema.sql` plus the scratch database's
`-Dsecuredev.test.mysql-url/-user/-password`. The folder survives restarts and is never committed.
