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

# Go-live rule (docs/deploy-checklist.md §4.3, 24 Dec): the packages Trivy flags (HIGH/CRITICAL with a fix) at exact
# versions, never a floating "apk upgrade". nginx and its (unused, but installed) modules come from nginx.org's own
# Alpine repository, as in the base image, verified with the nginx.org key the image already holds; the rest from
# Alpine 3.24 main (signed by Alpine). Alpine keeps only the newest build of a package, so these are the fixed
# versions or newer; a later bump fails the build instead of floating. The nginx.org repository line is removed
# again. Remove this layer once the pinned upstream base ships the fixes (re-scan with docker/scan-images.sh).
RUN set -eu; \
    echo "https://nginx.org/packages/alpine/v3.24/main" >> /etc/apk/repositories; \
    apk add --no-cache \
        'nginx=1.30.9-r1' 'nginx-module-geoip=1.30.9-r1' 'nginx-module-image-filter=1.30.9-r1' \
        'nginx-module-njs=1.30.9.1.0.3-r1' 'nginx-module-xslt=1.30.9-r1' \
        'brotli-libs=1.2.1-r0' 'libxml2=2.13.9-r5' 'libxslt=1.1.43-r4' 'libexpat=2.11.0-r0' \
        'libcrypto3=3.5.10-r0' 'libssl3=3.5.10-r0' 'busybox=1.37.0-r35' 'busybox-binsh=1.37.0-r35' \
        'ssl_client=1.37.0-r35' 'curl=8.23.0-r0' 'libcurl=8.23.0-r0' 'musl=1.2.6-r3' 'musl-utils=1.2.6-r3' \
        'zlib=1.4-r0'; \
    sed -i '\#nginx.org/packages#d' /etc/apk/repositories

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
