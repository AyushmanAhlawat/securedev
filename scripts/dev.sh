#!/usr/bin/env bash
# Starts, stops and shows the local development stack: Redis + Mailpit (containers), backend (./mvnw spring-boot:run)
# and frontend (npm run dev). Logs go to logs/ (git-ignored).
#   scripts/dev.sh start | stop | status
set -uo pipefail

# shellcheck source=scripts/lib.sh
. "$(dirname "$0")/lib.sh"

BACKEND_PID="$LOG_DIR/backend.pid"
FRONTEND_PID="$LOG_DIR/frontend.pid"

# The pid in FILE when that process is still the one dev.sh started (pids get reused).
live_pid() {
  local pid
  [ -f "$1" ] || return 1
  pid="$(cat "$1")"
  kill -0 "$pid" 2>/dev/null && ps -o command= -p "$pid" | grep -qE "$2" && echo "$pid"
}

# Children first, so the JVM that spring-boot:run forks and Vite's node process stop too.
kill_tree() {
  local child
  for child in $(pgrep -P "$1" 2>/dev/null); do kill_tree "$child"; done
  kill -TERM "$1" 2>/dev/null || true
}

wait_for_port() {
  local port="$1" seconds="$2" waited=0
  while [ "$waited" -lt "$seconds" ]; do
    port_open "$port" && return 0
    sleep 2
    waited=$((waited + 2))
  done
  return 1
}

start_containers() {
  local container
  if ! docker_up; then bad "Docker is not running" "start Docker Desktop (macOS) or: systemctl --user start docker"; return; fi
  for container in "$REDIS_CONTAINER" "$MAILPIT_CONTAINER"; do
    case "$(container_state "$container")" in
      running) ok "$container already running" ;;
      "") bad "$container does not exist" "scripts/setup.sh" ;;
      *) docker start "$container" >/dev/null && ok "$container started" ;;
    esac
  done
}

start() {
  mkdir -p "$LOG_DIR"
  start_containers
  if live_pid "$BACKEND_PID" "mvnw|maven|spring-boot" >/dev/null; then
    ok "backend already running (started by dev.sh)"
  elif port_open "$BACKEND_PORT"; then
    note "port $BACKEND_PORT is in use by a backend not started here: left alone"
  else
    (cd "$ROOT/backend" || exit 1; nohup ./mvnw spring-boot:run > "$LOG_DIR/backend.log" 2>&1 & echo $! > "$BACKEND_PID")
    ok "backend starting (logs/backend.log)"
  fi
  if live_pid "$FRONTEND_PID" "npm|vite|node" >/dev/null; then
    ok "frontend already running (started by dev.sh)"
  elif port_open "$FRONTEND_PORT"; then
    note "port $FRONTEND_PORT is in use by a frontend not started here: left alone"
  else
    (cd "$ROOT/frontend" || exit 1; nohup npm run dev -- --port "$FRONTEND_PORT" --strictPort > "$LOG_DIR/frontend.log" 2>&1 & echo $! > "$FRONTEND_PID")
    ok "frontend starting (logs/frontend.log)"
  fi
  echo "Waiting for the backend (the first start compiles and runs the database migrations)..."
  if wait_for_port "$BACKEND_PORT" 240; then ok "backend on http://localhost:$BACKEND_PORT"; else bad "backend not up after 4 minutes" "tail -n 50 logs/backend.log"; fi
  if wait_for_port "$FRONTEND_PORT" 30; then ok "open http://localhost:$FRONTEND_PORT"; else bad "frontend not up" "tail -n 50 logs/frontend.log"; fi
}

stop() {
  local pid
  if pid="$(live_pid "$FRONTEND_PID" "npm|vite|node")"; then kill_tree "$pid"; ok "frontend stopped"; else note "frontend: nothing started by dev.sh"; fi
  rm -f "$FRONTEND_PID"
  if pid="$(live_pid "$BACKEND_PID" "mvnw|maven|spring-boot")"; then kill_tree "$pid"; ok "backend stopped"; else note "backend: nothing started by dev.sh"; fi
  rm -f "$BACKEND_PID"
  if docker_up; then
    for container in "$REDIS_CONTAINER" "$MAILPIT_CONTAINER"; do
      if [ "$(container_state "$container")" = "running" ]; then docker stop "$container" >/dev/null && ok "$container stopped"; fi
    done
  fi
  note "Redis keeps nothing on disk: everyone is signed out after the next start"
}

status() {
  local container state
  if live_pid "$BACKEND_PID" "mvnw|maven|spring-boot" >/dev/null; then ok "backend running (dev.sh, logs/backend.log)"
  elif port_open "$BACKEND_PORT"; then ok "backend: port $BACKEND_PORT in use (not started by dev.sh)"
  else note "backend stopped"; fi
  if live_pid "$FRONTEND_PID" "npm|vite|node" >/dev/null; then ok "frontend running (dev.sh, logs/frontend.log)"
  elif port_open "$FRONTEND_PORT"; then ok "frontend: port $FRONTEND_PORT in use (not started by dev.sh)"
  else note "frontend stopped"; fi
  if docker_up; then
    for container in "$REDIS_CONTAINER" "$MAILPIT_CONTAINER"; do
      state="$(container_state "$container")"
      if [ "$state" = "running" ]; then ok "$container running"; else note "$container ${state:-missing}"; fi
    done
  else
    note "Docker is not running"
  fi
}

case "${1:-}" in
  start) start ;;
  stop) stop ;;
  status) status ;;
  *) echo "usage: scripts/dev.sh start | stop | status" >&2; exit 2 ;;
esac
