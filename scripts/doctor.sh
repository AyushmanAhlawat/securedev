#!/usr/bin/env bash
# Read-only health check of a local SecureDev setup: tools, settings (key names only, never values), MySQL, Redis,
# Mailpit, Docker images and the database's Flyway version. One ✔/✖ line per check, with a fix hint.
# Exit 1 when anything required is missing. Changes nothing.
set -uo pipefail

# shellcheck source=scripts/lib.sh
. "$(dirname "$0")/lib.sh"

missing=0
fail() { bad "$1" "${2:-}"; missing=$((missing + 1)); }

step "Tools ($(os_name), $(uname -m))"
if has git; then ok "git $(git --version | awk '{ print $3 }')"; else fail "git missing" "$(install_hint git)"; fi

java_v="$(java_version)"
if [ -z "$java_v" ]; then
  fail "Java missing (need $JAVA_MIN+)" "$(install_hint java)"
elif version_ge "$java_v" "$JAVA_MIN"; then
  ok "Java $java_v"
else
  fail "Java $java_v is too old (need $JAVA_MIN+)" "$(install_hint java)"
fi

if [ -x "$ROOT/backend/mvnw" ]; then
  ok "Maven wrapper (backend/mvnw, Maven $(sed -n 's#.*apache-maven-\([0-9.]*\)-bin.zip#\1#p' "$ROOT/backend/.mvn/wrapper/maven-wrapper.properties"))"
else
  fail "backend/mvnw missing or not executable" "git checkout backend/mvnw && chmod +x backend/mvnw"
fi

node_v="$(node_version)"
if [ -z "$node_v" ]; then
  fail "Node.js missing (need $NODE_MIN+, .nvmrc: $(cat "$ROOT/.nvmrc"))" "$(install_hint node)"
elif version_ge "$node_v" "$NODE_MIN"; then
  ok "Node.js $node_v, npm $(npm --version 2>/dev/null)"
else
  fail "Node.js $node_v is too old (need $NODE_MIN+)" "$(install_hint node)"
fi

if ! has docker; then
  fail "Docker missing" "$(install_hint docker)"
elif ! docker_up; then
  fail "Docker is installed but not running" "start Docker Desktop (macOS) or: systemctl --user start docker (Linux rootless)"
else
  docker_mode=""
  if docker info --format '{{.SecurityOptions}}' 2>/dev/null | grep -q rootless; then docker_mode=", rootless"; fi
  ok "Docker $(docker version --format '{{.Server.Version}}' 2>/dev/null)$docker_mode"
fi

if has mysql; then ok "MySQL client $(mysql --version | awk '{ print $3 }')"; else fail "MySQL client missing" "$(install_hint mysql)"; fi
if has curl; then ok "curl"; else fail "curl missing" "$(install_hint curl)"; fi
if has ngrok; then ok "ngrok (optional)"; else note "ngrok not installed (optional, only for GitHub webhooks): $(install_hint ngrok)"; fi

step "Settings (key names only)"
if [ ! -f "$BACKEND_ENV" ]; then
  fail "backend/.env missing" "scripts/setup.sh"
else
  mode="$(stat -c '%a' "$BACKEND_ENV" 2>/dev/null || stat -f '%Lp' "$BACKEND_ENV")"   # GNU first: GNU stat -f means file system
  if [ "$mode" = "600" ]; then ok "backend/.env (mode 600)"; else fail "backend/.env has mode $mode" "chmod 600 backend/.env"; fi

  state_store="$(env_get "$BACKEND_ENV" SECUREDEV_STATE_STORE)"
  required="SECUREDEV_DB_USERNAME SECUREDEV_DB_PASSWORD SECUREDEV_TOTP_KEY"
  if [ "$state_store" != "memory" ]; then required="$required SECUREDEV_REDIS_PASSWORD"; fi
  for key in $required; do
    if [ -n "$(env_get "$BACKEND_ENV" "$key")" ]; then ok "$key set"; else fail "$key empty" "scripts/setup.sh fills it"; fi
  done
  totp_bytes="$(env_get "$BACKEND_ENV" SECUREDEV_TOTP_KEY | base64 -d 2>/dev/null | wc -c | tr -d ' ')"
  if [ -n "$(env_get "$BACKEND_ENV" SECUREDEV_TOTP_KEY)" ] && [ "$totp_bytes" != "32" ]; then
    fail "SECUREDEV_TOTP_KEY is not 32 bytes of base64" "empty it in backend/.env and run scripts/setup.sh (resets every authenticator)"
  fi
  if [ "$state_store" = "memory" ]; then
    note "SECUREDEV_STATE_STORE=memory: Redis is not used (sessions are lost on restart)"
  fi
  if [ "$(env_get "$BACKEND_ENV" SECUREDEV_REDIS_PORT)" != "$REDIS_PORT" ] && [ "$state_store" != "memory" ]; then
    fail "SECUREDEV_REDIS_PORT is not $REDIS_PORT (securedev-redis)" "set SECUREDEV_REDIS_PORT=$REDIS_PORT in backend/.env"
  fi

  for key in GITHUB_APP_ID GITHUB_APP_PRIVATE_KEY_PATH GITHUB_APP_SLUG GITHUB_APP_CLIENT_ID GITHUB_APP_CLIENT_SECRET \
             GITHUB_REDIRECT_URI; do
    if [ -n "$(env_get "$BACKEND_ENV" "$key")" ]; then ok "$key set"; else fail "$key empty" "README.md → GitHub App"; fi
  done
  client_id="$(env_get "$BACKEND_ENV" GITHUB_APP_CLIENT_ID)"
  if [ -n "$client_id" ] && [ "${client_id#Iv}" = "$client_id" ]; then
    fail "GITHUB_APP_CLIENT_ID does not start with Iv (the backend refuses to start)" "use the GitHub App's Client ID, not an OAuth App's"
  fi
  key_path="$(env_get "$BACKEND_ENV" GITHUB_APP_PRIVATE_KEY_PATH)"
  if [ -n "$key_path" ]; then
    case "$key_path" in /*) ;; *) key_path="$ROOT/backend/$key_path" ;; esac
    if [ -f "$key_path" ]; then ok "GitHub App private key file exists"; else fail "GITHUB_APP_PRIVATE_KEY_PATH: no file there" "README.md → GitHub App"; fi
  fi
  if [ -n "$(env_get "$BACKEND_ENV" GITHUB_WEBHOOK_SECRET)" ]; then ok "GITHUB_WEBHOOK_SECRET set"; else note "GITHUB_WEBHOOK_SECRET empty (webhooks are refused)"; fi
  for key in GITHUB_CLIENT_ID GITHUB_CLIENT_SECRET; do
    if env_has_key "$BACKEND_ENV" "$key"; then ok "$key present (may stay empty)"; else fail "$key line missing (the backend needs the key, even empty)" "add the line $key= to backend/.env"; fi
  done
fi
if [ -f "$FRONTEND_ENV" ]; then ok "frontend/.env"; else note "frontend/.env absent (the defaults are used)"; fi
if [ -d "$ROOT/frontend/node_modules" ]; then ok "frontend/node_modules"; else fail "frontend dependencies not installed" "cd frontend && npm ci"; fi

step "Services"
db_url_parts
if port_open "$DB_URL_PORT"; then ok "MySQL listening on $DB_URL_PORT"; else fail "nothing listens on MySQL port $DB_URL_PORT" "macOS: brew services start mysql · Linux: systemctl start mysql"; fi
db_user="$(env_get "$BACKEND_ENV" SECUREDEV_DB_USERNAME)"
db_password="$(env_get "$BACKEND_ENV" SECUREDEV_DB_PASSWORD)"
if has mysql && [ -n "$db_user" ] && [ -n "$db_password" ] && port_open "$DB_URL_PORT"; then
  cnf="$(mysql_option_file "$db_user" "$db_password" "$DB_URL_HOST" "$DB_URL_PORT")"
  if mysql --defaults-extra-file="$cnf" -N -e "SELECT 1" "$DB_URL_NAME" >/dev/null 2>&1; then
    ok "MySQL: the app user can open database $DB_URL_NAME"
    latest="$(find "$ROOT/backend/src/main/resources/db/migration" -name 'V*__*.sql' | sed 's#.*/V\([0-9]*\)__.*#\1#' | sort -n | tail -n 1)"
    applied="$(mysql --defaults-extra-file="$cnf" -N -e "SELECT version FROM flyway_schema_history WHERE success = 1 ORDER BY installed_rank DESC LIMIT 1" "$DB_URL_NAME" 2>/dev/null)"
    if [ -z "$applied" ]; then
      note "Flyway: no tables yet (the backend creates them on its first start; latest migration V$latest)"
    elif [ "$applied" = "$latest" ]; then
      ok "Flyway: database at V$applied (latest)"
    else
      note "Flyway: database at V$applied, code has V$latest (applied on the next backend start)"
    fi
  else
    fail "MySQL: the app user cannot open database $DB_URL_NAME" "scripts/setup.sh (creates the database and user)"
  fi
  rm -f "$cnf"
  unset db_password
fi

if [ "$(env_get "$BACKEND_ENV" SECUREDEV_STATE_STORE)" = "memory" ]; then
  note "Redis check skipped (SECUREDEV_STATE_STORE=memory)"
elif ! docker_up; then
  fail "Redis: Docker is not running" "start Docker"
elif [ "$(container_state "$REDIS_CONTAINER")" != "running" ]; then
  fail "Redis: $REDIS_CONTAINER is not running" "scripts/dev.sh start (or scripts/setup.sh to create it)"
else
  pong="$(REDISCLI_AUTH="$(env_get "$BACKEND_ENV" SECUREDEV_REDIS_PASSWORD)" \
    docker exec -e REDISCLI_AUTH "$REDIS_CONTAINER" redis-cli --no-auth-warning --user securedev ping 2>/dev/null)"
  if [ "$pong" = "PONG" ]; then
    ok "Redis: $REDIS_CONTAINER answers with the password from backend/.env (127.0.0.1:$REDIS_PORT)"
  else
    fail "Redis: $REDIS_CONTAINER refuses the password in backend/.env" "docker rm -f $REDIS_CONTAINER && scripts/setup.sh"
  fi
fi

if has curl && curl -fsS -o /dev/null "http://127.0.0.1:$MAILPIT_UI_PORT/livez" 2>/dev/null; then
  ok "Mailpit: http://127.0.0.1:$MAILPIT_UI_PORT (SMTP 127.0.0.1:$MAILPIT_SMTP_PORT)"
else
  fail "Mailpit not answering on 127.0.0.1:$MAILPIT_UI_PORT" "scripts/dev.sh start (or scripts/setup.sh to create it)"
fi

if port_open "$BACKEND_PORT"; then note "port $BACKEND_PORT in use (the backend is probably running)"; else note "port $BACKEND_PORT free (backend not running)"; fi
if port_open "$FRONTEND_PORT"; then note "port $FRONTEND_PORT in use (the frontend is probably running)"; else note "port $FRONTEND_PORT free (frontend not running)"; fi

step "Docker images"
if docker_up; then
  for name in $IMAGE_NAMES; do
    if docker image inspect "securedev-$name:1" >/dev/null 2>&1; then ok "securedev-$name:1"; else fail "securedev-$name:1 missing" "scripts/build-images.sh"; fi
  done
else
  fail "Docker images not checked (Docker is not running)" "start Docker"
fi

printf '\n'
if [ "$missing" -eq 0 ]; then
  echo "doctor: everything required is in place."
else
  echo "doctor: $missing required item(s) missing (✖ above)."
  exit 1
fi
