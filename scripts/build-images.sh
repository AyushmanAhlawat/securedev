#!/usr/bin/env bash
# Builds the SecureDev Docker images (docker/README.md → Build), then checks each one offline: non-root user, no
# setuid files, no git/ssh/sudo (the workspace images also no curl/wget; the installer has curl on purpose).
#   scripts/build-images.sh                 build the missing images
#   scripts/build-images.sh --force         rebuild all six (workspace containers and gateways are then recreated)
#   scripts/build-images.sh base npm-proxy  only these (names as in docker/)
set -euo pipefail

# shellcheck source=scripts/lib.sh
. "$(dirname "$0")/lib.sh"

force=0
names=""
for arg in "$@"; do
  case "$arg" in
    --force) force=1 ;;
    -h|--help) sed -n '2,6p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
    *)
      case " $IMAGE_NAMES " in *" $arg "*) names="$names $arg" ;; *) echo "unknown image: $arg ($IMAGE_NAMES)" >&2; exit 2 ;; esac
      ;;
  esac
done
[ -n "$names" ] || names="$IMAGE_NAMES"
docker_up || { echo "Docker is not running." >&2; exit 1; }

offline_check() {
  local image="$1" forbidden
  case "$image" in
    securedev-base:1|securedev-base-tauri:1) forbidden="git ssh sudo wget curl" ;;
    securedev-installer:1) forbidden="git ssh sudo wget" ;;   # curl on purpose (docker/README.md)
    *) forbidden="git ssh sudo" ;;                            # Alpine-based services: busybox wget/curl from upstream
  esac
  docker run --rm --network none --label managed-by=securedev --entrypoint sh "$image" -c '
    [ "$(id -u)" != "0" ] || { echo "runs as root"; exit 1; }
    for tool in '"$forbidden"'; do command -v "$tool" >/dev/null 2>&1 && { echo "found $tool"; exit 1; }; done
    found="$(find / -xdev \( -perm -4000 -o -perm -2000 \) -type f 2>/dev/null | head -n 1)"
    [ -z "$found" ] || { echo "setuid/setgid file: $found"; exit 1; }
    echo "offline check passed (user $(id -u), no setuid, forbidden tools absent)"'
}

echo "SecureDev images:$names"
for name in $names; do
  image="securedev-$name:1"
  if [ "$force" -eq 0 ] && docker image inspect "$image" >/dev/null 2>&1; then
    ok "$image present (--force rebuilds)"
    continue
  fi
  echo "-- building $image (the base images take several minutes)"
  docker build -t "$image" --label "securedev.image=$name" "$ROOT/docker/$name"
  if [ "$name" = "base" ]; then
    # Label-only step: record the installed DB client versions (docker/README.md → Build).
    clients="$(docker run --rm --network none securedev-base:1 cat /etc/securedev/clients)"
    printf 'FROM securedev-base:1\n' | docker build -q -t securedev-base:1 --label securedev.image=base \
      --label "securedev.clients=$clients" - >/dev/null
  fi
  offline_check "$image"
  ok "$image built"
done
echo "Rebuilt images change their content id: workspace containers are recreated on their next open, gateways and the npm proxy on the next start of SecureDev."
