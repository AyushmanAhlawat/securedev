# shellcheck shell=bash
# The settings below are used by the scripts that source this file.
# shellcheck disable=SC2034
# Shared by scripts/setup.sh, scripts/doctor.sh, scripts/dev.sh and scripts/build-images.sh.
# Bash 3.2 compatible (the bash macOS ships). Nothing here ever prints a value from a .env file.

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BACKEND_ENV="$ROOT/backend/.env"
FRONTEND_ENV="$ROOT/frontend/.env"
LOG_DIR="$ROOT/logs"

# The same pinned images as docs/local-setup.md (multi-arch indexes: arm64 and amd64).
REDIS_IMAGE="redis@sha256:19f8c410eb398a34e767a57c9fd37cb9fb6e8c7b34439db8e8b856d861c10669"
MAILPIT_IMAGE="axllent/mailpit@sha256:1f1a10999bb1ff72519f4d2693b1e08d878dd90f3beeb6abb5ecf1889f960721"
REDIS_CONTAINER="securedev-redis"
MAILPIT_CONTAINER="securedev-mailpit"
REDIS_PORT=6390
MAILPIT_UI_PORT=8025
MAILPIT_SMTP_PORT=1025
BACKEND_PORT=8080
FRONTEND_PORT=5173
DB_NAME="secureDev"
DB_USER="securedev"
# The app connects over TCP, so the account is 'securedev'@'127.0.0.1': it matches with or without skip-name-resolve.
JAVA_MIN=21
NODE_MIN="22.12"
# Build order matters: base-tauri and installer start FROM securedev-base:1.
IMAGE_NAMES="base base-tauri installer package-gateway npm-proxy preview-gateway"

ok()   { printf '  \342\234\224 %s\n' "$1"; }
bad()  { printf '  \342\234\226 %s\n' "$1"; if [ -n "${2:-}" ]; then printf '      fix: %s\n' "$2"; fi; }
note() { printf '  \302\267 %s\n' "$1"; }
step() { printf '\n== %s\n' "$1"; }

os_name() {
  case "$(uname -s)" in
    Darwin) echo macos ;;
    Linux) echo linux ;;
    *) echo other ;;
  esac
}

has() { command -v "$1" >/dev/null 2>&1; }

# The value of KEY in FILE (the last line wins, like Java properties); empty when missing. Never printed by callers.
env_get() {
  [ -f "$1" ] || return 0
  grep -E "^$2=" "$1" | tail -n 1 | cut -d= -f2-
}

env_has_key() { [ -f "$1" ] && grep -qE "^$2=" "$1"; }

# Writes VALUE for KEY only when the key is missing or empty: an existing value is never replaced. The value travels
# through the environment (not argv) and is never echoed. Keeps the file's mode.
env_fill() {
  local file="$1" key="$2" tmp
  if [ -n "$(env_get "$file" "$key")" ]; then return 0; fi
  tmp="$(mktemp "$file.XXXXXX")"
  chmod 600 "$tmp"
  ENV_FILL_KEY="$key" ENV_FILL_VALUE="$3" awk '
    BEGIN { key = ENVIRON["ENV_FILL_KEY"]; value = ENVIRON["ENV_FILL_VALUE"]; done = 0 }
    index($0, key "=") == 1 && !done && length($0) == length(key) + 1 { print key "=" value; done = 1; next }
    { print }
    END { if (!done) print key "=" value }
  ' "$file" > "$tmp"
  mv "$tmp" "$file"
}

# A random secret from the OS's secure source: letters and digits only (safe in .env, option files and URLs).
random_secret() {
  head -c 48 /dev/urandom | base64 | tr -d '/+=\n' | cut -c "1-${1:-40}"
}

# 32 random bytes, base64 (SECUREDEV_TOTP_KEY).
random_key32() {
  head -c 32 /dev/urandom | base64 | tr -d '\n'
}

sha256_hex() {
  if has sha256sum; then sha256sum | cut -d' ' -f1; else shasum -a 256 | cut -d' ' -f1; fi
}

# True when something accepts TCP connections on 127.0.0.1:PORT or [::1]:PORT (Vite on macOS listens on ::1 only).
port_open() {
  (exec 3<>"/dev/tcp/127.0.0.1/$1") 2>/dev/null || (exec 3<>"/dev/tcp/::1/$1") 2>/dev/null
}

# version_ge 21.0.1 21 → true. Dotted numbers only.
version_ge() {
  awk -v a="$1" -v b="$2" 'BEGIN {
    na = split(a, x, "."); nb = split(b, y, "."); n = na > nb ? na : nb
    for (i = 1; i <= n; i++) { if ((x[i] + 0) > (y[i] + 0)) exit 0; if ((x[i] + 0) < (y[i] + 0)) exit 1 }
    exit 0 }'
}

java_version() {
  has java || return 0
  java -version 2>&1 | awk -F'"' '/version/ { print $2; exit }'
}

node_version() {
  has node || return 0
  node --version 2>/dev/null | sed 's/^v//'
}

docker_up() { has docker && docker info >/dev/null 2>&1; }

container_state() {
  docker inspect --format '{{.State.Status}}' "$1" 2>/dev/null || true
}

# The install command for a missing tool on this OS. Commands starting with "brew" are the only ones setup.sh may run
# itself (no sudo); everything else is printed for the person to run.
install_hint() {
  case "$(os_name):$1" in
    macos:git) echo "brew install git" ;;
    macos:java) echo "brew install openjdk@21" ;;
    macos:node) echo "brew install node@22" ;;
    macos:docker) echo "brew install --cask docker" ;;
    macos:mysql) echo "brew install mysql" ;;
    macos:ngrok) echo "brew install ngrok" ;;
    macos:curl) echo "brew install curl" ;;
    linux:git) echo "sudo apt-get install -y git   (Fedora: sudo dnf install -y git)" ;;
    linux:java) echo "sudo apt-get install -y openjdk-21-jdk   (Fedora: sudo dnf install -y java-21-openjdk-devel)" ;;
    linux:node) echo "nvm install   (reads .nvmrc; nvm: https://github.com/nvm-sh/nvm)" ;;
    linux:docker) echo "Docker Engine, then rootless mode: https://docs.docker.com/engine/security/rootless/" ;;
    linux:mysql) echo "MySQL 26.7 from the MySQL APT/YUM repository: https://dev.mysql.com/downloads/" ;;
    linux:ngrok) echo "https://ngrok.com/download" ;;
    linux:curl) echo "sudo apt-get install -y curl   (Fedora: sudo dnf install -y curl)" ;;
    *) echo "see README.md → Prerequisites" ;;
  esac
}

# A temporary MySQL option file (mode 600, removed by the caller) so no password ever appears in argv.
# Arguments: user password host port. Prints the file's path.
mysql_option_file() {
  local file
  file="$(mktemp "${TMPDIR:-/tmp}/securedev-mysql.XXXXXX")"
  chmod 600 "$file"
  printf '[client]\nuser="%s"\npassword="%s"\nhost="%s"\nport=%s\n' "$1" \
    "$(printf '%s' "$2" | sed 's/\\/\\\\/g; s/"/\\"/g')" "$3" "$4" > "$file"
  echo "$file"
}

# Host, port and database of SECUREDEV_DB_URL (jdbc:mysql://host:port/db?…), with the app's defaults.
db_url_parts() {
  local url rest hostport
  url="$(env_get "$BACKEND_ENV" SECUREDEV_DB_URL)"
  [ -n "$url" ] || url="jdbc:mysql://localhost:3306/securedev"
  rest="${url#jdbc:mysql://}"
  hostport="${rest%%/*}"
  DB_URL_HOST="${hostport%%:*}"
  DB_URL_PORT="3306"
  case "$hostport" in *:*) DB_URL_PORT="${hostport##*:}" ;; esac
  DB_URL_NAME="${rest#*/}"
  DB_URL_NAME="${DB_URL_NAME%%\?*}"
  if [ "$DB_URL_HOST" = "localhost" ]; then DB_URL_HOST="127.0.0.1"; fi
}
