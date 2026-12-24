#!/usr/bin/env bash
# Sets up SecureDev on this machine (macOS or Linux). Safe to run again: an existing backend/.env is never overwritten
# (only empty values are filled), existing containers and images are kept. Never uses sudo, never prints a secret.
#   scripts/setup.sh                 everything
#   scripts/setup.sh --check         only scripts/doctor.sh (changes nothing)
#   scripts/setup.sh --skip-images   leave out building the SecureDev Docker images
#   scripts/setup.sh --yes           answer yes to "Install now?" (still never sudo)
set -uo pipefail

# shellcheck source=scripts/lib.sh
. "$(dirname "$0")/lib.sh"

check_only=0
skip_images=0
assume_yes=0
for arg in "$@"; do
  case "$arg" in
    --check) check_only=1 ;;
    --skip-images) skip_images=1 ;;
    --yes) assume_yes=1 ;;
    -h|--help) sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *) echo "unknown option: $arg (see --help)" >&2; exit 2 ;;
  esac
done

if [ "$check_only" -eq 1 ]; then
  exec bash "$ROOT/scripts/doctor.sh"
fi

if [ "$(id -u)" -eq 0 ]; then
  echo "Run setup.sh as your own user, not as root (it never needs sudo)." >&2
  exit 2
fi

ready=""
todo=""
add_ready() { ready="$ready
  - $1"; }
add_todo() { todo="$todo
  - $1"; }

# "Install now? [y/N]": only for commands this script may run itself (Homebrew, no sudo). Default no.
ask() {
  local answer
  if [ "$assume_yes" -eq 1 ]; then return 0; fi
  if [ ! -t 0 ]; then return 1; fi
  printf '%s [y/N] ' "$1"
  read -r answer
  case "$answer" in y|Y|yes|YES) return 0 ;; *) return 1 ;; esac
}

offer_install() {
  local tool="$1" hint
  hint="$(install_hint "$tool")"
  case "$hint" in
    brew\ *)
      if ! has brew; then
        bad "$tool missing" "install Homebrew first (https://brew.sh), then: $hint"
      elif ask "    Install $tool now ($hint)?"; then
        # Word splitting is intended: the hint is a plain brew command line.
        # shellcheck disable=SC2086
        $hint && return 0
      fi
      ;;
    *) bad "$tool missing" "$hint   (needs sudo or a manual download: run it yourself, then run setup.sh again)" ;;
  esac
  return 1
}

# ---------------------------------------------------------------------------------------------------------------------
step "1. Prerequisites ($(os_name), $(uname -m))"
if [ "$(os_name)" = "other" ]; then
  echo "Only macOS and Linux are supported." >&2
  exit 2
fi
for tool in git curl; do
  if has "$tool"; then ok "$tool"; else offer_install "$tool"; fi
done

java_v="$(java_version)"
if [ -n "$java_v" ] && version_ge "$java_v" "$JAVA_MIN"; then
  ok "Java $java_v"
else
  [ -n "$java_v" ] && note "Java $java_v is too old (need $JAVA_MIN+)"
  offer_install java && note "Homebrew's openjdk@21 is keg-only: follow the 'brew info openjdk@21' note to put it on PATH"
fi

node_v="$(node_version)"
if [ -n "$node_v" ] && version_ge "$node_v" "$NODE_MIN"; then
  ok "Node.js $node_v"
else
  [ -n "$node_v" ] && note "Node.js $node_v is too old (need $NODE_MIN+)"
  offer_install node && note "Homebrew's node@22 is keg-only: follow the 'brew info node@22' note to put it on PATH"
fi

if has docker; then ok "Docker CLI"; else offer_install docker && note "open Docker Desktop once, then run setup.sh again"; fi
if has mysql; then ok "MySQL client $(mysql --version | awk '{ print $3 }')"; else
  offer_install mysql && note "start it: brew services start mysql"
fi
if has ngrok; then ok "ngrok (optional)"; else note "ngrok not installed (optional, only for GitHub webhooks): $(install_hint ngrok)"; fi

# ---------------------------------------------------------------------------------------------------------------------
step "2. backend/.env"
if [ -f "$BACKEND_ENV" ]; then
  ok "backend/.env exists: kept (only empty values are filled)"
else
  (umask 077 && cp "$ROOT/backend/.env.example" "$BACKEND_ENV")
  chmod 600 "$BACKEND_ENV"
  ok "backend/.env created from .env.example (mode 600)"
  if [ "$(os_name)" = "linux" ] && docker_up; then
    docker_endpoint="$(docker context inspect --format '{{.Endpoints.docker.Host}}' 2>/dev/null)"
    if [ -n "$docker_endpoint" ] && [ "$docker_endpoint" != "unix:///var/run/docker.sock" ]; then
      # Only in the file just created: the template's DOCKER_HOST becomes this machine's (rootless) socket.
      tmp="$(mktemp "$BACKEND_ENV.XXXXXX")" && chmod 600 "$tmp"
      ENDPOINT="$docker_endpoint" awk 'index($0, "DOCKER_HOST=") == 1 { print "DOCKER_HOST=" ENVIRON["ENDPOINT"]; next }
        { print }' "$BACKEND_ENV" > "$tmp" && mv "$tmp" "$BACKEND_ENV"
      ok "DOCKER_HOST set to this machine's Docker endpoint (rootless)"
    fi
  fi
fi
env_fill "$BACKEND_ENV" SECUREDEV_TOTP_KEY "$(random_key32)"
env_fill "$BACKEND_ENV" SECUREDEV_REDIS_PASSWORD "$(random_secret 40)"
env_fill "$BACKEND_ENV" SECUREDEV_REDIS_PORT "$REDIS_PORT"
env_fill "$BACKEND_ENV" GITHUB_WEBHOOK_SECRET "$(random_secret 40)"
env_fill "$BACKEND_ENV" SECUREDEV_DB_USERNAME "$DB_USER"
ok "local secrets present (TOTP key, Redis password, webhook secret): generated where empty, never shown"
add_ready "backend/.env with local secrets"

# ---------------------------------------------------------------------------------------------------------------------
step "3. frontend/.env"
if [ -f "$FRONTEND_ENV" ]; then
  ok "frontend/.env exists: kept"
else
  cp "$ROOT/frontend/.env.example" "$FRONTEND_ENV"
  ok "frontend/.env created from .env.example (public VITE_* values only)"
fi

# ---------------------------------------------------------------------------------------------------------------------
step "4. MySQL database $DB_NAME"
db_url_parts
db_user="$(env_get "$BACKEND_ENV" SECUREDEV_DB_USERNAME)"
db_done=0
# Both go into SQL as names: letters, digits and _ only.
if ! printf '%s\n%s\n' "$db_user" "$DB_URL_NAME" | grep -qvE '^[A-Za-z0-9_]+$'; then names_ok=1; else names_ok=0; fi
if [ "$names_ok" -eq 0 ]; then
  bad "SECUREDEV_DB_USERNAME or the database name in SECUREDEV_DB_URL has characters other than letters, digits and _" \
      "fix them in backend/.env"
  add_todo "fix the database name/user in backend/.env, then run scripts/setup.sh again"
elif ! has mysql; then
  bad "MySQL client missing: database step skipped" "$(install_hint mysql)"
  add_todo "install MySQL, then run scripts/setup.sh again"
elif ! port_open "$DB_URL_PORT"; then
  bad "MySQL is not running on port $DB_URL_PORT: database step skipped" "macOS: brew services start mysql · Linux: systemctl start mysql"
  add_todo "start MySQL, then run scripts/setup.sh again"
else
  app_password="$(env_get "$BACKEND_ENV" SECUREDEV_DB_PASSWORD)"
  if [ -n "$app_password" ]; then
    cnf="$(mysql_option_file "$db_user" "$app_password" "$DB_URL_HOST" "$DB_URL_PORT")"
    if mysql --defaults-extra-file="$cnf" -N -e "SELECT 1" "$DB_URL_NAME" >/dev/null 2>&1; then
      ok "database $DB_URL_NAME and user $db_user already work: nothing to do"
      db_done=1
    fi
    rm -f "$cnf"
  fi
  if [ "$db_done" -eq 0 ]; then
    # Hidden on a terminal; without one (automation) the first line of stdin, and no input means no password.
    printf '    MySQL root password (hidden; empty if none; used once, never stored): '
    read -rs root_password || root_password=""
    printf '\n'
    root_cnf="$(mysql_option_file root "$root_password" "$DB_URL_HOST" "$DB_URL_PORT")"
    unset root_password
    if ! mysql --defaults-extra-file="$root_cnf" -N -e "SELECT 1" >/dev/null 2>&1; then
      bad "could not sign in to MySQL as root" "create them yourself (Linux: sudo mysql), with the password from SECUREDEV_DB_PASSWORD in backend/.env:"
      if [ -z "$app_password" ]; then env_fill "$BACKEND_ENV" SECUREDEV_DB_PASSWORD "$(random_secret 32)"; fi
      printf "      CREATE DATABASE IF NOT EXISTS \`%s\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;\n" "$DB_URL_NAME"
      printf "      CREATE USER IF NOT EXISTS '%s'@'127.0.0.1' IDENTIFIED BY '<SECUREDEV_DB_PASSWORD from backend/.env>';\n" "$db_user"
      printf "      GRANT ALL PRIVILEGES ON \`%s\`.* TO '%s'@'127.0.0.1';\n" "$DB_URL_NAME" "$db_user"
      add_todo "create the MySQL database and user (statements above), then run scripts/doctor.sh"
    else
      mysql --defaults-extra-file="$root_cnf" -e \
        "CREATE DATABASE IF NOT EXISTS \`$DB_URL_NAME\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" \
        && ok "database $DB_URL_NAME (created if it was missing)"
      user_exists="$(mysql --defaults-extra-file="$root_cnf" -N -e \
        "SELECT COUNT(*) FROM mysql.user WHERE user = '$db_user' AND host = '127.0.0.1'")"
      set_password=0
      if [ "$user_exists" = "0" ]; then
        set_password=1
      elif ask "    MySQL user $db_user exists but does not work with backend/.env: give it the password from backend/.env?"; then
        set_password=1
      fi
      if [ "$set_password" -eq 1 ]; then
        env_fill "$BACKEND_ENV" SECUREDEV_DB_PASSWORD "$(random_secret 32)"
        verb="CREATE USER"
        [ "$user_exists" = "0" ] || verb="ALTER USER"
        # The password goes through stdin, never argv; quotes and backslashes escaped for SQL.
        printf "%s '%s'@'127.0.0.1' IDENTIFIED BY '%s';\n" "$verb" "$db_user" \
          "$(env_get "$BACKEND_ENV" SECUREDEV_DB_PASSWORD | sed "s/\\\\/\\\\\\\\/g; s/'/''/g")" \
          | mysql --defaults-extra-file="$root_cnf" && ok "MySQL user $db_user ready (password stored in backend/.env only)"
      fi
      mysql --defaults-extra-file="$root_cnf" -e "GRANT ALL PRIVILEGES ON \`$DB_URL_NAME\`.* TO '$db_user'@'127.0.0.1'" \
        && ok "$db_user may use $DB_URL_NAME (and nothing else)"
      cnf="$(mysql_option_file "$db_user" "$(env_get "$BACKEND_ENV" SECUREDEV_DB_PASSWORD)" "$DB_URL_HOST" "$DB_URL_PORT")"
      if mysql --defaults-extra-file="$cnf" -N -e "SELECT 1" "$DB_URL_NAME" >/dev/null 2>&1; then
        db_done=1
        ok "checked: the app user signs in"
      else
        bad "the app user still cannot sign in" "see README.md → Troubleshooting"
      fi
      rm -f "$cnf"
    fi
    rm -f "$root_cnf"
  fi
  unset app_password
fi
[ "$db_done" -eq 1 ] && add_ready "MySQL database $DB_URL_NAME and app user $db_user (Flyway creates the tables on the first backend start)"

# ---------------------------------------------------------------------------------------------------------------------
step "5. Docker: Redis, Mailpit, SecureDev images"
if ! docker_up; then
  bad "Docker is not installed or not running: Redis, Mailpit and the images are skipped" "start Docker Desktop (macOS) or: systemctl --user start docker (Linux rootless)"
  add_todo "start Docker, then run scripts/setup.sh again"
else
  # Redis: the hardened flags of docs/local-setup.md §4b. The password reaches Redis only as its SHA-256 (ACL "#<hash>"),
  # so not even docker inspect shows it.
  case "$(container_state "$REDIS_CONTAINER")" in
    running) ok "$REDIS_CONTAINER running" ;;
    "")
      if port_open "$REDIS_PORT"; then
        bad "port $REDIS_PORT is already in use by something else: $REDIS_CONTAINER not created" "free the port (README.md → Troubleshooting)"
      else
        redis_hash="$(env_get "$BACKEND_ENV" SECUREDEV_REDIS_PASSWORD | tr -d '\n' | sha256_hex)"
        docker run -d --name "$REDIS_CONTAINER" --label managed-by=securedev --restart unless-stopped \
          --user 999:999 --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 256m \
          -p "127.0.0.1:$REDIS_PORT:6379" "$REDIS_IMAGE" \
          redis-server --user default off --user securedev on "#$redis_hash" '~*' '&*' +@all -@dangerous +info \
          --save '' --appendonly no --maxmemory 200mb --maxmemory-policy volatile-ttl >/dev/null \
          && ok "$REDIS_CONTAINER started on 127.0.0.1:$REDIS_PORT"
        unset redis_hash
      fi
      ;;
    *) docker start "$REDIS_CONTAINER" >/dev/null && ok "$REDIS_CONTAINER started again" ;;
  esac
  sleep 1
  pong="$(REDISCLI_AUTH="$(env_get "$BACKEND_ENV" SECUREDEV_REDIS_PASSWORD)" \
    docker exec -e REDISCLI_AUTH "$REDIS_CONTAINER" redis-cli --no-auth-warning --user securedev ping 2>/dev/null)"
  if [ "$pong" = "PONG" ]; then
    add_ready "Redis ($REDIS_CONTAINER, 127.0.0.1:$REDIS_PORT, password from backend/.env)"
  elif [ -n "$(container_state "$REDIS_CONTAINER")" ]; then
    bad "$REDIS_CONTAINER does not accept the password in backend/.env (it was created with another one)" \
        "docker rm -f $REDIS_CONTAINER && scripts/setup.sh   (Redis keeps nothing on disk: you are signed out)"
    add_todo "recreate $REDIS_CONTAINER (line above)"
  fi

  case "$(container_state "$MAILPIT_CONTAINER")" in
    running) ok "$MAILPIT_CONTAINER running" ;;
    "")
      if port_open "$MAILPIT_UI_PORT" || port_open "$MAILPIT_SMTP_PORT"; then
        bad "port $MAILPIT_UI_PORT or $MAILPIT_SMTP_PORT is already in use: $MAILPIT_CONTAINER not created" "free the ports (README.md → Troubleshooting)"
      else
        docker run -d --name "$MAILPIT_CONTAINER" --label managed-by=securedev --restart unless-stopped \
          --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges --memory 128m \
          -p "127.0.0.1:$MAILPIT_SMTP_PORT:1025" -p "127.0.0.1:$MAILPIT_UI_PORT:8025" "$MAILPIT_IMAGE" >/dev/null \
          && ok "$MAILPIT_CONTAINER started (http://127.0.0.1:$MAILPIT_UI_PORT)"
      fi
      ;;
    *) docker start "$MAILPIT_CONTAINER" >/dev/null && ok "$MAILPIT_CONTAINER started again" ;;
  esac
  [ "$(container_state "$MAILPIT_CONTAINER")" = "running" ] && add_ready "Mailpit (http://127.0.0.1:$MAILPIT_UI_PORT)"

  if [ "$skip_images" -eq 1 ]; then
    note "SecureDev images skipped (--skip-images)"
    add_todo "build the SecureDev images: scripts/build-images.sh"
  elif bash "$ROOT/scripts/build-images.sh"; then
    add_ready "SecureDev Docker images"
  else
    add_todo "fix the image build (output above), then: scripts/build-images.sh"
  fi
fi

# ---------------------------------------------------------------------------------------------------------------------
step "6. Dependencies"
if has npm; then
  if [ -d "$ROOT/frontend/node_modules" ] && (cd "$ROOT/frontend" && npm ls --depth=0 >/dev/null 2>&1); then
    ok "frontend dependencies already installed"
  elif (cd "$ROOT/frontend" && npm ci --no-audit --no-fund); then
    ok "frontend: npm ci"
  else
    bad "npm ci failed (output above)"
  fi
  [ -d "$ROOT/frontend/node_modules" ] && add_ready "frontend dependencies"
else
  bad "npm missing: frontend dependencies skipped" "$(install_hint node)"
fi
java_v="$(java_version)"
if [ -n "$java_v" ] && version_ge "$java_v" "$JAVA_MIN"; then
  # Its own build folder: never backend/target, which a running backend uses.
  if (cd "$ROOT/backend" && ./mvnw -q -DskipTests -Dsecuredev.build.dir=target-setup dependency:go-offline); then
    ok "backend: Maven dependencies downloaded"
    add_ready "backend dependencies"
  else
    bad "backend dependencies could not be downloaded (output above)"
  fi
else
  bad "Java $JAVA_MIN+ missing: backend dependencies skipped" "$(install_hint java)"
fi

# ---------------------------------------------------------------------------------------------------------------------
step "7. Check"
bash "$ROOT/scripts/doctor.sh"
doctor_status=$?

for key in GITHUB_APP_ID GITHUB_APP_PRIVATE_KEY_PATH GITHUB_APP_SLUG GITHUB_APP_CLIENT_ID GITHUB_APP_CLIENT_SECRET GITHUB_REDIRECT_URI; do
  if [ -z "$(env_get "$BACKEND_ENV" "$key")" ]; then
    add_todo "fill in the GitHub App values in backend/.env (README.md → GitHub App); the backend does not start without them"
    break
  fi
done
copy_cmd="pbcopy"
[ "$(os_name)" = "linux" ] && copy_cmd="xclip -selection clipboard"
add_todo "put the generated webhook secret into your GitHub App (copies it without showing it): grep '^GITHUB_WEBHOOK_SECRET=' backend/.env | cut -d= -f2- | $copy_cmd"

printf '\n== Summary\nReady:%s\n' "${ready:-
  - (nothing yet)}"
printf 'Still to do by you:%s\n' "$todo"
open_cmd="open"
[ "$(os_name)" = "linux" ] && open_cmd="xdg-open"
printf '\nNext:\n  scripts/dev.sh start\n  %s http://localhost:%s\n' "$open_cmd" "$FRONTEND_PORT"
exit "$doctor_status"
