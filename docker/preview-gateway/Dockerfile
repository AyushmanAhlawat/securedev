# securedev-preview-gateway:1 — Feature I4 app preview: the ONLY way from the SecureDev backend into a workspace's
# dev server. Published on 127.0.0.1 only; answers only requests that carry this start's key, come from its edge
# network, and name EXACTLY a target SecureDev allowed (one workspace container address + port per open preview).
# Holds no credentials besides that per-start key (written by the backend, mounted read-only). No access log.
#
# Build (from the securedev/ folder):
#   docker build -t securedev-preview-gateway:1 --label securedev.image=preview-gateway docker/preview-gateway

# Same digest-pinned nginx as the package gateway (unprivileged variant: runs as uid 101).
FROM nginxinc/nginx-unprivileged:stable-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03

USER root

# Only our config: no default site, no entrypoint scripts (nothing is rendered at start).
RUN set -eu; \
    rm -f /etc/nginx/conf.d/*.conf; \
    find /docker-entrypoint.d -type f -delete; \
    mkdir -p -m 0755 /etc/securedev-preview; \
    find / -xdev -type f -perm /6000 -exec chmod a-s {} + 2>/dev/null || true; \
    if [ -n "$(find / -xdev -type f -perm /6000 2>/dev/null)" ]; then echo "setuid/setgid files remain" >&2; exit 1; fi

COPY --chmod=0444 nginx.conf /etc/nginx/nginx.conf

USER 101:101
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --start-period=5s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/healthz || exit 1
