#!/usr/bin/env bash
# J5.3: scans SecureDev's images with Trivy (pinned by digest) for HIGH and CRITICAL vulnerabilities.
#   docker/scan-images.sh [image ...]        default: the six SecureDev images
# Each image is exported with "docker save" and scanned from the tar file: the scanner never gets the Docker socket.
# Reports (JSON) go to backend/.local-test-data/image-scan/ (git-ignored); the summary is printed. Exit 1 when an image has a
# CRITICAL finding that has a fix (that blocks a release, docker/README.md).
set -euo pipefail

TRIVY_IMAGE="aquasec/trivy@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36"   # 0.77.0
root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/backend/.local-test-data/image-scan"
work="$(mktemp -d "${TMPDIR:-/tmp}/securedev-scan.XXXXXX")"
trap 'rm -rf "$work"' EXIT
mkdir -p "$out" "$out/cache"

if [ "$#" -eq 0 ]; then
  set -- securedev-base:1 securedev-base-tauri:1 securedev-installer:1 securedev-package-gateway:1 \
         securedev-npm-proxy:1 securedev-preview-gateway:1
fi

blocking=0
printf '%-30s %8s %8s %14s %14s\n' IMAGE CRITICAL HIGH CRIT-FIXABLE HIGH-FIXABLE
for image in "$@"; do
  [[ "$image" =~ ^securedev-[a-z0-9-]+:[A-Za-z0-9._-]+$ ]] || { echo "not a SecureDev image: $image" >&2; exit 2; }
  name="${image%%:*}"
  docker save -o "$work/$name.tar" "$image"
  docker run --rm --name "securedev-trivy-scan-$name" --label managed-by=securedev --label securedev.kind=image-scan \
      --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges \
      -v "$work:/scan:ro" -v "$out/cache:/cache" "$TRIVY_IMAGE" image --quiet --cache-dir /cache \
      --input "/scan/$name.tar" --scanners vuln --severity HIGH,CRITICAL --format json > "$out/$name.json"
  status=0
  python3 - "$out/$name.json" "$image" <<'PY' || status=$?
import json, sys
report = json.load(open(sys.argv[1]))
counts = {"CRITICAL": [0, 0], "HIGH": [0, 0]}
for result in report.get("Results") or []:
    for vulnerability in result.get("Vulnerabilities") or []:
        severity = vulnerability.get("Severity")
        if severity in counts:
            counts[severity][0] += 1
            if vulnerability.get("FixedVersion"):
                counts[severity][1] += 1
print(f"{sys.argv[2]:<30} {counts['CRITICAL'][0]:>8} {counts['HIGH'][0]:>8} {counts['CRITICAL'][1]:>14} {counts['HIGH'][1]:>14}")
sys.exit(3 if counts["CRITICAL"][1] else 0)
PY
  if [ "$status" -eq 3 ]; then blocking=1; elif [ "$status" -ne 0 ]; then exit "$status"; fi
  rm -f "$work/$name.tar"
done
echo "reports: $out/<image>.json"
exit "$blocking"
