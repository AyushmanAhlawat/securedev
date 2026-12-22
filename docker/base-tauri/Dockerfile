# securedev-base-tauri:1 — L0b: securedev-base:1 + the Linux libraries Tauri v2 builds need.
# Windows/macOS installers stay in CI; members run cargo build/test and the web frontend here.
#
# Build (from the securedev/ folder, AFTER securedev-base:1):
#   docker build -t securedev-base-tauri:1 --label securedev.image=base-tauri docker/base-tauri

FROM securedev-base:1

USER root

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        libwebkit2gtk-4.1-dev libgtk-3-dev libayatana-appindicator3-dev librsvg2-dev libxdo-dev \
    && { apt-get purge -y git openssh-client curl wget sudo 2>/dev/null || true; } \
    && rm -rf /var/lib/apt/lists/*

RUN find / -xdev -type f -perm /6000 -exec chmod a-s {} + 2>/dev/null || true

RUN set -eu; \
    for forbidden_tool in git ssh scp sftp curl wget sudo; do \
        if command -v "${forbidden_tool}" >/dev/null 2>&1; then echo "${forbidden_tool} must not be in the image" >&2; exit 1; fi; \
    done; \
    if [ -n "$(find / -xdev -type f -perm /6000 2>/dev/null)" ]; then echo "setuid/setgid files remain" >&2; exit 1; fi

USER 1000:1000
WORKDIR /workspace
CMD ["sleep", "infinity"]
