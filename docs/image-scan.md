# Image scan (J5.3)

Scanner: Trivy 0.77.0, `aquasec/trivy@sha256:6c905f47039ccead7e05e9c452b9a880e02d5a410d7eb6b70fa71fd9f7f54a36`,
run by `docker/scan-images.sh` (each image exported with `docker save`; the scanner never gets the Docker socket;
HIGH and CRITICAL only; JSON reports in `backend/.local-test-data/image-scan/`, git-ignored). The script exits 1 when
an image has a CRITICAL finding that has a fix: that blocks a release.

## First scan — 24 Dec 2026

| Image | CRITICAL | HIGH | CRITICAL with a fix | HIGH with a fix |
|---|---:|---:|---:|---:|
| securedev-base:1 | 14 | 313 | 0 | 2 |
| securedev-base-tauri:1 | 14 | 319 | 0 | 2 |
| securedev-installer:1 (before → after rebuild) | 43 → 14 | 597 → 313 | 29 → **0** | 286 → 2 |
| securedev-package-gateway:1 | 5 | 34 | **5** | 34 |
| securedev-npm-proxy:1 | 0 | 26 | 0 | 25 |
| securedev-preview-gateway:1 | 5 | 34 | **5** | 34 |

### What was fixed
- **installer**: it had been built on 21 Dec from an older `securedev-base:1` (rebuilt 23 Dec), so it carried an old
  `linux-libc-dev` (29 CRITICAL, 284 HIGH). Rebuilt from the current base: now the same as the base. Offline check
  after the build: mise and curl present; git, ssh, scp, sftp, wget, sudo absent; no setuid files.

### Open (needs a decision or upstream)
- **package-gateway / preview-gateway** (5 CRITICAL with a fix: `nginx` 1.30.6 → 1.30.7, `brotli-libs` 1.2.0 → 1.2.1;
  HIGH in libxml2, libexpat, busybox, openssl): the pinned base `nginxinc/nginx-unprivileged:stable-alpine` is
  already the newest digest of its tag; upstream has not published nginx 1.30.7 for it yet. `mainline-alpine`
  (nginx 1.31.7) was scanned too: still Alpine 3.24.2 with 1 CRITICAL (brotli) and 32 HIGH, so switching gains
  little. **Decided (24 Dec):** wait for the upstream rebuild and re-scan; go-live requires 0 fixable CRITICAL. If
  upstream is still not fixed at go-live, both gateway Dockerfiles get the flagged packages at their fixed versions,
  pinned (`apk add --no-cache 'nginx=<fixed>' …`; never a floating `apk upgrade`), until upstream ships them
  (`docs/deploy-checklist.md` §4.3).
  Exposure (checked against the CVE titles and our configs): the 4 nginx CRITICAL findings are in the mail proxy,
  HTTP/3 and HTTP/2 (2): none of these is configured in either gateway (no `mail`, `http2`, `quic`/`http3`). The
  HIGH ones that do apply: the **resolver** use-after-free (CVE-2026-123634; the package gateway and the installer
  egress use `resolver 127.0.0.11`, Docker's DNS, which only answers from the container's networks) and a TLS-connection
  DoS (CVE-2026-118899; the gateways terminate no TLS, the egress stream only reads the ClientHello). The brotli
  CRITICAL is a library the nginx image ships; no brotli module is loaded. Both gateways face internal networks only.
- **base / base-tauri** (14 CRITICAL, all `linux-libc-dev` = kernel headers used by build-essential; no fixed version
  in Ubuntu 24.04 yet; headers are not the running kernel). 2 HIGH with a fix (`login`, `passwd`; no setuid bit in
  our images, so not reachable by a workspace user): fixed by the next monthly rebuild (apt picks up the updates).
- **npm-proxy** (25 HIGH with a fix): Verdaccio's bundled `tar` 7.5.22 (fix 7.5.24); comes with the next Verdaccio
  release of the pinned tag. Verdaccio only talks to the gateway and the npm registry.

## Re-scan — 24 Dec 2026 (feature/messages-fonts-gateways): 0 fixable CRITICAL on every image

| Image | CRITICAL | HIGH | CRITICAL with a fix | HIGH with a fix |
|---|---:|---:|---:|---:|
| securedev-base:1 | 14 | 313 | 0 | 2 |
| securedev-base-tauri:1 | 14 | 319 | 0 | 2 |
| securedev-installer:1 | 14 | 313 | 0 | 2 |
| securedev-package-gateway:1 | 5 → **0** | 34 → **0** | 5 → **0** | 34 → **0** |
| securedev-npm-proxy:1 | 0 | 26 | 0 | 25 |
| securedev-preview-gateway:1 | 5 → **0** | 34 → **0** | 5 → **0** | 34 → **0** |

Upstream `nginxinc/nginx-unprivileged:stable-alpine` still had the same digest (nginx 1.30.6), so the agreed rule was
applied to both gateway Dockerfiles: every flagged package at an exact version. nginx (1.30.9-r1) and its installed
modules come from nginx.org's own Alpine repository, the base image's source, verified with the nginx.org key the
image already holds (Alpine's own `nginx` package conflicts with nginx.org's modules and ships `stream` separately);
the rest from Alpine 3.24 main. Alpine keeps only the newest build of a package, so several are newer than Trivy's
"fixed" version (nginx 1.30.9 ≥ 1.30.7, libexpat 2.11.0 ≥ 2.10.0, openssl 3.5.10 ≥ 3.5.9-r2, zlib 1.4 ≥ 1.3.2-r1).
Offline check after the build: nginx 1.30.9 with `stream_ssl_preread`, `nginx -t` successful (package gateway with
the installer-egress stream file; preview gateway with a per-start config), no setuid/setgid files, git/ssh/scp/sftp/
sudo absent, the nginx.org repository line removed again. Remove the layer once upstream ships the fixes.

Still open, not blocking (no CRITICAL with a fix): base/base-tauri/installer `login`/`passwd` (HIGH, next monthly
rebuild), npm-proxy's bundled `tar` (HIGH, next Verdaccio release).

