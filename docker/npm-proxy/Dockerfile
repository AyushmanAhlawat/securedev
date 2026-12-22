# securedev-npm-proxy:1 — Verdaccio (MIT) as the npm cache behind the package gateway. Reachable ONLY from the
# gateway (network securedev-packages-backend); its own internet access is for registry.npmjs.org.
#
# Build (from the securedev/ folder):
#   docker build -t securedev-npm-proxy:1 --label securedev.image=npm-proxy docker/npm-proxy

# Verdaccio 6 pinned by digest (runs as uid 10001 "verdaccio"). To update: resolve the new digest of the tag,
# replace it here, rebuild and review the change.
FROM verdaccio/verdaccio:6@sha256:f403915a0c8b3e943cb81ca590c265baf6b5ca016d8e83233b7f53a66a99423b

USER root
COPY --chmod=0444 config.yaml /verdaccio/conf/config.yaml
RUN set -eu; \
    find / -xdev -type f -perm /6000 -exec chmod a-s {} + 2>/dev/null || true; \
    if [ -n "$(find / -xdev -type f -perm /6000 2>/dev/null)" ]; then echo "setuid/setgid files remain" >&2; exit 1; fi

# Only /verdaccio/storage (the mounted storage folder) and /tmp (tmpfs) are writable at run time.
USER ${VERDACCIO_USER_UID}
EXPOSE 4873
HEALTHCHECK --interval=15s --timeout=3s --start-period=10s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:4873/-/ping || exit 1
