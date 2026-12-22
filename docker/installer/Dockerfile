# securedev-installer:1 — ONLY for the short-lived mise installer container (decision 10, amended):
# securedev-base:1 + curl, because rustup's installer downloads with curl. Workspace containers never use
# this image: securedev-base:1 and securedev-base-tauri:1 stay free of curl/wget/git/ssh.
#
# Build (from the securedev/ folder, AFTER securedev-base:1):
#   docker build -t securedev-installer:1 --label securedev.image=installer docker/installer

FROM securedev-base:1

USER root

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*

# Still no setuid/setgid programs, no git/ssh/sudo.
RUN find / -xdev -type f -perm /6000 -exec chmod a-s {} + 2>/dev/null || true
RUN set -eu; \
    for forbidden_tool in git ssh scp sftp wget sudo; do \
        if command -v "${forbidden_tool}" >/dev/null 2>&1; then echo "${forbidden_tool} must not be in the image" >&2; exit 1; fi; \
    done; \
    if [ -n "$(find / -xdev -type f -perm /6000 2>/dev/null)" ]; then echo "setuid/setgid files remain" >&2; exit 1; fi

USER 1000:1000
WORKDIR /tmp
CMD ["mise", "--help"]
