# securedev-base:1 — L0 image for workspace terminals and the server-side mise installer.
# No languages (they come read-only from the toolchain store), no git/ssh/curl/wget/sudo.
# DB clients for project services: psql, mysql, redis-cli (apt, by name) and mongosh (pinned, checksum-verified).
#
# Build (from the securedev/ folder):
#   docker build -t securedev-base:1 --label securedev.image=base docker/base

# Ubuntu 24.04 pinned by digest (multi-arch index, resolved 2026-12-19). To update: rebuild with the new
# digest of "ubuntu:24.04" and review the change.

# ---------- Stage 1: download ONE pinned mise release and verify its SHA256 ----------
# One pinned mongosh release for every stage (the SHA256 pins are in the mongosh stage).
ARG MONGOSH_VERSION=2.14.4
# Feature C2: the file helper's version, built into the binary AND set as the image label securedev.files-helper.
# The backend refuses to start when the image's label is older than it expects: raise both together.
ARG FILES_HELPER_VERSION=3

FROM ubuntu:24.04@sha256:b70dd3c4c01054b2d52f59986b17a9b070612a0a8eee1bc8a8dde885bd120e18 AS mise-download

ARG MISE_VERSION=2026.10.1
# Optional extra pin: when set, the binary must ALSO match this hash (copy it from the release's SHASUMS256.txt).
ARG MISE_SHA256=""
ARG TARGETARCH

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /download
RUN set -eu; \
    case "${TARGETARCH}" in \
        amd64) mise_arch="x64" ;; \
        arm64) mise_arch="arm64" ;; \
        *) echo "Unsupported architecture: ${TARGETARCH}" >&2; exit 1 ;; \
    esac; \
    asset="mise-v${MISE_VERSION}-linux-${mise_arch}"; \
    base_url="https://github.com/jdx/mise/releases/download/v${MISE_VERSION}"; \
    curl --fail --silent --show-error --location --proto '=https' --tlsv1.2 -o mise "${base_url}/${asset}"; \
    curl --fail --silent --show-error --location --proto '=https' --tlsv1.2 -o SHASUMS256.txt "${base_url}/SHASUMS256.txt"; \
    published_sha256="$(awk -v asset="${asset}" '{ name = $2; sub(/^\.\//, "", name); if (name == asset) print $1 }' SHASUMS256.txt)"; \
    actual_sha256="$(sha256sum mise | awk '{ print $1 }')"; \
    if [ -z "${published_sha256}" ]; then echo "No published checksum for ${asset}" >&2; exit 1; fi; \
    if [ "${published_sha256}" != "${actual_sha256}" ]; then echo "mise checksum mismatch" >&2; exit 1; fi; \
    if [ -n "${MISE_SHA256}" ] && [ "${MISE_SHA256}" != "${actual_sha256}" ]; then echo "mise does not match the pinned MISE_SHA256" >&2; exit 1; fi; \
    chmod 0755 mise
# (No "mise --version" here: that command always calls mise.jdx.dev to look for updates.)

# ---------- Stage 1b: ONE pinned mongosh release, checksum-verified (Feature I3) ----------
# The SHA256 values were recorded on 2026-12-21 when 2.14.4 was chosen (trust on first use); the build fails on any
# mismatch. A signature check against MongoDB's key is a follow-up.
FROM ubuntu:24.04@sha256:b70dd3c4c01054b2d52f59986b17a9b070612a0a8eee1bc8a8dde885bd120e18 AS mongosh-download

ARG MONGOSH_VERSION
ARG MONGOSH_SHA256_ARM64=1709414191eee59c0066f8b343db25bc342978ba5bff141ce2d77f3d8e0a49bb
ARG MONGOSH_SHA256_X64=1af802ab2bc0230487001d1920fd7ef36bce7088812958e24e84d2b42e36c81d
ARG TARGETARCH

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /download
RUN set -eu; \
    case "${TARGETARCH}" in \
        amd64) mongosh_arch="x64"; expected_sha256="${MONGOSH_SHA256_X64}" ;; \
        arm64) mongosh_arch="arm64"; expected_sha256="${MONGOSH_SHA256_ARM64}" ;; \
        *) echo "Unsupported architecture: ${TARGETARCH}" >&2; exit 1 ;; \
    esac; \
    asset="mongosh-${MONGOSH_VERSION}-linux-${mongosh_arch}"; \
    curl --fail --silent --show-error --location --proto '=https' --tlsv1.2 -o mongosh.tgz \
        "https://github.com/mongodb-js/mongosh/releases/download/v${MONGOSH_VERSION}/${asset}.tgz"; \
    echo "${expected_sha256}  mongosh.tgz" | sha256sum -c -; \
    tar -xzf mongosh.tgz; \
    install -m 0755 "${asset}/bin/mongosh" /download/mongosh; \
    if [ -f "${asset}/bin/mongosh_crypt_v1.so" ]; then install -m 0644 "${asset}/bin/mongosh_crypt_v1.so" /download/; fi

# ---------- Stage 1c: the file helper (Feature C2), built from source with ONE pinned Go toolchain ----------
# Standard library only, static (CGO_ENABLED=0), no network while building. Built on the build machine's
# architecture and cross-compiled for the target one. Go SHA256 values from go.dev/dl (recorded 2026-12-22).
FROM --platform=$BUILDPLATFORM ubuntu:24.04@sha256:b70dd3c4c01054b2d52f59986b17a9b070612a0a8eee1bc8a8dde885bd120e18 AS files-helper-build

ARG FILES_HELPER_VERSION
ARG GO_VERSION=1.27.5
ARG GO_SHA256_ARM64=6646f0fca41f88090aef3ebbfc2b93a80b33c329f16f8a140302809eea0ebbdb
ARG GO_SHA256_AMD64=174b28eaedab04ef98bf14ee72d24122d14f66fcde618c76028b61d9f88fff91
ARG BUILDARCH
ARG TARGETARCH

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/*

RUN set -eu; \
    case "${BUILDARCH}" in \
        amd64) expected_sha256="${GO_SHA256_AMD64}" ;; \
        arm64) expected_sha256="${GO_SHA256_ARM64}" ;; \
        *) echo "Unsupported architecture: ${BUILDARCH}" >&2; exit 1 ;; \
    esac; \
    curl --fail --silent --show-error --location --proto '=https' --tlsv1.2 -o /tmp/go.tgz \
        "https://go.dev/dl/go${GO_VERSION}.linux-${BUILDARCH}.tar.gz"; \
    echo "${expected_sha256}  /tmp/go.tgz" | sha256sum -c -; \
    tar -C /usr/local -xzf /tmp/go.tgz; \
    rm /tmp/go.tgz

WORKDIR /src
COPY files-helper/ ./
RUN set -eu; \
    export CGO_ENABLED=0 GOOS=linux GOARCH="${TARGETARCH}" GOTOOLCHAIN=local GOPROXY=off GOCACHE=/tmp/go-cache; \
    /usr/local/go/bin/go vet ./...; \
    /usr/local/go/bin/go build -trimpath -ldflags "-s -w -buildid= -X main.helperVersion=${FILES_HELPER_VERSION}" \
        -o /out/securedev-files .

# ---------- Stage 2: the final image (only the mise binary is copied over) ----------
FROM ubuntu:24.04@sha256:b70dd3c4c01054b2d52f59986b17a9b070612a0a8eee1bc8a8dde885bd120e18

ENV DEBIAN_FRONTEND=noninteractive \
    LANG=C.UTF-8 \
    LC_ALL=C.UTF-8

# DB clients for the project services (Feature I3): pinned by package NAME + the Ubuntu digest above (exact patch
# versions vanish from the archive and would break the monthly rebuild). The installed versions are recorded in
# /etc/securedev/clients and copied into the image label securedev.clients (see docker/README.md).
ARG MONGOSH_VERSION
ARG FILES_HELPER_VERSION

RUN apt-get update \
    && apt-get install -y --no-install-recommends \
        bash build-essential ca-certificates pkg-config libssl-dev python3 \
        postgresql-client-16 mysql-client-8.0 redis-tools \
    && { apt-get purge -y git openssh-client openssh-server curl wget sudo 2>/dev/null || true; } \
    && rm -rf /var/lib/apt/lists/* \
    && mkdir -p /etc/securedev \
    && { dpkg-query -W -f='${Package}=${Version} ' postgresql-client-16 mysql-client-8.0 redis-tools; \
         echo "mongosh=${MONGOSH_VERSION}"; } > /etc/securedev/clients

COPY --from=mise-download --chmod=0755 /download/mise /usr/local/bin/mise
COPY --from=mongosh-download /download/ /usr/local/lib/mongosh/
RUN ln -s /usr/local/lib/mongosh/mongosh /usr/local/bin/mongosh
# Feature C2: the file helper, owned by root and not writable by dev.
COPY --from=files-helper-build --chown=0:0 --chmod=0755 /out/securedev-files /usr/local/libexec/securedev-files
LABEL securedev.files-helper="${FILES_HELPER_VERSION}"

# Ubuntu 24.04 ships a user "ubuntu" with uid 1000: replace it with "dev" (1000:1000).
RUN set -eu; \
    if id ubuntu >/dev/null 2>&1; then userdel --remove ubuntu; fi; \
    groupadd --gid 1000 dev; \
    useradd --uid 1000 --gid 1000 --create-home --shell /bin/bash dev; \
    mkdir -p /workspace /opt/securedev/toolchains; \
    chown dev:dev /workspace

# No setuid/setgid programs (su, passwd, mount, ...): nothing to escalate to root with.
RUN find / -xdev -type f -perm /6000 -exec chmod a-s {} + 2>/dev/null || true

# Fail the build if a forbidden tool or a setuid file is still present.
RUN set -eu; \
    for forbidden_tool in git ssh scp sftp curl wget sudo; do \
        if command -v "${forbidden_tool}" >/dev/null 2>&1; then echo "${forbidden_tool} must not be in the image" >&2; exit 1; fi; \
    done; \
    if [ -n "$(find / -xdev -type f -perm /6000 2>/dev/null)" ]; then echo "setuid/setgid files remain" >&2; exit 1; fi; \
    if [ "$(stat -c '%u:%g %a' /usr/local/libexec/securedev-files)" != "0:0 755" ]; then echo "file helper must be root-owned 0755" >&2; exit 1; fi; \
    if [ "$(/usr/local/libexec/securedev-files version)" != "${FILES_HELPER_VERSION}" ]; then echo "file helper version does not match" >&2; exit 1; fi

# Never self-update or look for new mise versions (the version command still does; SecureDev never runs it).
ENV MISE_YES=1 \
    MISE_DISABLE_UPDATE_WARNING=1 \
    MISE_AUTO_UPDATE=false \
    HOME=/home/dev

USER 1000:1000
WORKDIR /workspace
CMD ["sleep", "infinity"]
