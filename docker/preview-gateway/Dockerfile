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
