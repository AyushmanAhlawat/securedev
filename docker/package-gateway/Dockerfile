# securedev-package-gateway:1 — the ONLY thing a workspace container can reach (DNS name "packages").
# nginx, non-root, downloads only: GET/HEAD, everything else 405; per-source rate limit (429);
# /npm/ → the Verdaccio npm cache, /crates/ → its own crates.io cache, /maven2/ → its own Maven Central cache
# (T-G1). Holds no credentials.
#
# Build (from the securedev/ folder):
#   docker build -t securedev-package-gateway:1 --label securedev.image=package-gateway docker/package-gateway

# nginx (unprivileged variant: runs as uid 101) pinned by digest. To update: resolve the new digest of the
# tag, replace it here, rebuild and review the change.
FROM nginxinc/nginx-unprivileged:stable-alpine@sha256:f5116ed4606f3eb015dd4a8e28cb9b351476dc0ad4bc6e9f93b19cec130cdf03

USER root

# Only our config: no default site, and only the envsubst step of the image's entrypoint.
RUN set -eu; \
    rm -f /etc/nginx/conf.d/*.conf; \
    mkdir -p -m 0755 /etc/nginx/templates; \
    find /docker-entrypoint.d -type f ! -name '20-envsubst-on-templates.sh' -delete; \
    find / -xdev -type f -perm /6000 -exec chmod a-s {} + 2>/dev/null || true; \
    if [ -n "$(find / -xdev -type f -perm /6000 2>/dev/null)" ]; then echo "setuid/setgid files remain" >&2; exit 1; fi

COPY --chmod=0444 nginx.conf /etc/nginx/nginx.conf
COPY --chmod=0444 proxy-headers.conf /etc/nginx/securedev-proxy-headers.conf
COPY --chmod=0444 maven-upstream.conf /etc/nginx/securedev-maven-upstream.conf
COPY --chmod=0444 templates/gateway.conf.template /etc/nginx/templates/gateway.conf.template

# Limits come from SecureDev (securedev.packages.*); these are only the image defaults.
# The template is rendered into /tmp (a tmpfs): the root filesystem stays read-only.
ENV NGINX_ENVSUBST_OUTPUT_DIR=/tmp \
    NGINX_ENVSUBST_FILTER=^GATEWAY_ \
    GATEWAY_REQUESTS_PER_SECOND=50 \
    GATEWAY_REQUEST_BURST=300 \
    GATEWAY_CONNECTIONS_PER_SOURCE=128 \
    GATEWAY_CRATES_CACHE_MAX_SIZE=20g \
    GATEWAY_MAVEN_CACHE_MAX_SIZE=20g

USER 101:101
EXPOSE 80
HEALTHCHECK --interval=15s --timeout=3s --start-period=5s --retries=3 \
    CMD wget -q -O /dev/null http://127.0.0.1/healthz || exit 1
