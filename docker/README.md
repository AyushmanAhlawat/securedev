# SecureDev images

| Image | Folder | What it is |
|---|---|---|
| `securedev-base:1` | `base/` | L0: Ubuntu 24.04, user `dev` (1000:1000), build tools, `python3`, one pinned `mise`, DB clients for project services (`psql`, `mysql`, `redis-cli` from apt by name; `mongosh` pinned + SHA256-checked). No languages, no git/ssh/curl/wget/sudo, no setuid files. The file helper `/usr/local/libexec/securedev-files` (Feature C2, root-owned 0755, label `securedev.files-helper`). |
| `securedev-base-tauri:1` | `base-tauri/` | L0b: `securedev-base:1` + the Linux libraries Tauri v2 needs (webkit2gtk 4.1, gtk3, appindicator, rsvg, xdo). |
| `securedev-installer:1` | `installer/` | ONLY for the short-lived mise installer container: `securedev-base:1` + `curl` (rustup's installer downloads with curl). Never used for workspace containers. |
| `securedev-package-gateway:1` | `package-gateway/` | Feature I2: nginx (non-root, uid 101). The ONLY thing a workspace container can reach (DNS name `packages`). GET/HEAD only (everything else 405), per-source rate limit (429), JSON access log (time, source, method, path, status; never headers). `/npm/` → Verdaccio, `/crates/` → its own crates.io cache, `/maven2/` → its own Maven Central cache (T-G1; metadata 10 min, artifacts a year; no "." or ".." path segments). |
| `securedev-npm-proxy:1` | `npm-proxy/` | Feature I2: Verdaccio (MIT, non-root uid 10001) as a read-only npm cache. No publish/unpublish/sign-up, no web UI, no audit endpoint. Reachable only from the gateway. |

Ubuntu 24.04 is pinned by digest in `base/Dockerfile` (both stages). To move to a newer Ubuntu, replace
the digest on both `FROM` lines and rebuild all three images.

Languages are never baked in. They come read-only from the toolchain store (L1), which `mise` fills
on the server in a short-lived installer container.

**Java (T-G1).** Temurin JDK 17 and 21 and Maven 3.9 are installed from SecureDev's own lock,
`backend/src/main/resources/toolchain/pinned-tools.lock` (mise lockfile entries: exact version + checksum for
linux-x64 and linux-arm64). The installer runs `mise install <tool>` in mise's locked mode against that one entry: a
different version or a changed archive is refused. The installed Maven gets SecureDev's `conf/settings.xml` (every
repository through `http://packages/maven2`, local repository in the workspace cache); workspaces get `JAVA_HOME` and
`MVNW_REPOURL` (the Maven wrapper downloads Maven through the gateway too). No Gradle toolchain (its ~130 MB
distribution, and the wrapper downloads from services.gradle.org). To move to newer versions: in
`securedev-installer:1` write a mise.toml with `java = ["temurin-17", "temurin-21"]` and `maven = "3.9"`, run
`mise lock --platform linux-x64,linux-arm64`, review the URLs and checksums, replace the entries in the lock file.

## Build

`scripts/build-images.sh` runs the steps below for all six images in the right order. It builds only the missing
images unless you pass `--force`, records the base's client label, and runs the offline check on each one: non-root,
no setuid/setgid files, no git/ssh/sudo, and no curl/wget in the workspace images. To build one image by hand, from
the `securedev/` folder (the build context is only the image's own folder):

```sh
docker build -t securedev-base:1 --label securedev.image=base docker/base
docker build -t securedev-base-tauri:1 --label securedev.image=base-tauri docker/base-tauri
docker build -t securedev-installer:1 --label securedev.image=installer docker/installer
```

Build `securedev-base:1` first: the other two start from it.

After building the base, record the installed DB client versions in its label (a label-only step: nothing is
reinstalled, so the label always matches what is in the image):

```sh
CLIENTS="$(docker run --rm --network none securedev-base:1 cat /etc/securedev/clients)"
printf 'FROM securedev-base:1\n' | docker build -t securedev-base:1 --label securedev.image=base \
  --label "securedev.clients=$CLIENTS" -
docker image inspect --format '{{index .Config.Labels "securedev.clients"}}' securedev-base:1
```

### File helper (Feature C2)

`base/files-helper/` is a small Go program (standard library only, static, `CGO_ENABLED=0`) that does every list,
read, save and create of SecureDev's file API **inside** the workspace container as `dev`. Every path is resolved from
`/workspace` with `openat2(RESOLVE_BENEATH | NO_MAGICLINKS | NO_XDEV)`; writes add `RESOLVE_NO_SYMLINKS`. Argv only
(never a shell), content on stdin, NUL-separated output, fixed exit codes (see `main.go`). `self-test` checks that
the kernel has `openat2`/`renameat2` (exit 22 if not: Linux < 5.6, or amd64 emulation on an arm64 Mac); the backend
runs it once per server and answers 503 for file operations if it fails. Saves are atomic (new file
in the same folder, fsync, rename over the old one, old mode kept).

Helper v3 (C2 Part 3) adds `rename <from> <to>` (both parent folders opened without links, the entry itself must not
be a link, `renameat2(RENAME_NOREPLACE)` → exit 11 when the target exists) and `delete <path> <0|1> <max-entries>`
(a file, an empty folder, or with 1 a whole folder: entries are counted first through directory handles — more than
the maximum is exit 23 and nothing is removed — then removed deepest first; a link inside is removed itself, never
followed; a non-empty folder without 1 is exit 16). Rebuilding the base image changes its ID: workspace containers
are recreated on their next open.

- Built in the `files-helper-build` stage with ONE Go toolchain pinned by version + SHA256 per architecture
  (`GO_VERSION`, `GO_SHA256_ARM64/AMD64`, from go.dev/dl), cross-compiled for the target architecture, `go vet`
  first, no network while compiling (`GOPROXY=off`, `GOTOOLCHAIN=local`).
- `FILES_HELPER_VERSION` is built into the binary AND set as the label `securedev.files-helper`. The backend refuses to
  start when an image's label is older than it expects (`WorkspaceFileHelperImageCheck`): raise both together when the
  helper's protocol changes, rebuild `securedev-base:1` and then `securedev-base-tauri:1`.
- The build fails unless the helper is root-owned 0755 and reports the expected version.
- amd64 check on an arm64 Mac: `docker build --platform linux/amd64 -t securedev-base-amd64-test:1 docker/base`, then
  `mvn test -Dtest=FileHelperKernelDockerTest -Dsecuredev.test.base-image=securedev-base-amd64-test:1`. Emulation has
  no `openat2`, so this proves the 503 path only; the amd64 helper itself must be verified on a real x86_64 Linux.

The apt clients are pinned by package name + the Ubuntu digest (exact patch versions vanish from the archive).
`mongosh` is pinned by version and SHA256 (`MONGOSH_VERSION`, `MONGOSH_SHA256_ARM64/X64`; recorded when the
version was chosen). A rebuilt image (same name, new content) recreates workspace containers on their next start.

### Package gateway and npm proxy (Feature I2)

Both start from public images pinned by digest (`FROM name:tag@sha256:...`). Resolve the digest of the tag,
put it on the `FROM` line, then build:

```sh
docker buildx imagetools inspect nginxinc/nginx-unprivileged:stable-alpine --format '{{json .Manifest.Digest}}'
docker buildx imagetools inspect verdaccio/verdaccio:6 --format '{{json .Manifest.Digest}}'
docker build -t securedev-package-gateway:1 --label securedev.image=package-gateway docker/package-gateway
docker build -t securedev-npm-proxy:1 --label securedev.image=npm-proxy docker/npm-proxy
```

SecureDev starts both itself (never by hand in production): read-only root filesystem, all capabilities dropped,
no-new-privileges, CPU/memory/process limits, labels `managed-by=securedev` + `securedev.role`, and only the
storage folder (`securedev.packages.storage-root-directory`) writable.

Networks (created by SecureDev, labelled `managed-by=securedev`):

| Network | Internal | Members |
|---|---|---|
| `securedev-egress` | no (internet) | gateway, Verdaccio |
| `securedev-packages-backend` | yes | gateway, Verdaccio (alias `verdaccio`) |
| one per workspace | yes | that workspace container + the gateway (alias `packages`) |
| `securedev-installer-egress-<instance>` (J1.8, only when `securedev.installer-egress.restricted=true`) | yes | the gateway + toolchain installer runs |

Workspace containers never share a network, and have no route anywhere but the gateway.

**Pinned package layer (24 Dec, go-live rule):** both gateway Dockerfiles install the packages Trivy flagged at
exact versions (nginx 1.30.9-r1 + modules from nginx.org's Alpine repository, the rest from Alpine 3.24 main), then
remove the nginx.org repository line. Remove the layer once the pinned upstream base ships the fixes. Both images
were rebuilt: the gateway containers are recreated on the next start of SecureDev.

**J1.8 (24 Dec):** `nginx.conf` now has `stream { include /var/cache/securedev-gateway/egress/*.conf; }`. With the
installer egress restricted (production), SecureDev writes `egress/installer-egress.conf` into the gateway's storage:
port 443 passes TLS through unchanged (`ssl_preread`, nothing decrypted) to the allow-listed host names only, and only
from the installer network's subnet (`allow <subnet>; deny all;`). Without the file the glob matches nothing and there
is no stream server. The image was rebuilt for this (`nginx -t` checked with and without the file): the gateway
container is recreated on its next start.

The base build downloads one pinned mise release from GitHub and checks it against the release's
published `SHASUMS256.txt`; the build fails on a mismatch. To also pin the hash itself, copy the line
for your architecture from that file and pass it:

```sh
docker build -t securedev-base:1 --label securedev.image=base \
  --build-arg MISE_SHA256=<sha256 of mise-v2026.10.1-linux-arm64> docker/base
```

Change the mise version with `--build-arg MISE_VERSION=<version without the v>`.

## Vulnerability scan (J5.3) and monthly rebuild

After every build, and at least monthly:
```sh
docker/scan-images.sh                       # all six images; exit 1 = a CRITICAL finding with a fix (blocks a release)
docker/scan-images.sh securedev-installer:1 # one image
```
Results and decisions: `docs/image-scan.md`. Monthly rebuild (first Monday of the month):
1. Resolve the current digest of every base image (`docker buildx imagetools inspect <tag> --format '{{json .Manifest.Digest}}'`),
   put it on the `FROM` lines, review the change (release notes).
2. Check each pinned download (mise, mongosh, Go, Rust, …) for a newer release; update version **and** checksums
   per architecture.
3. Build in this order: base → base-tauri → installer (both start `FROM securedev-base:1`), package-gateway,
   npm-proxy, preview-gateway. A stale installer (built on an older base) was the main finding of the first scan.
4. Run the offline check below for each image, then `docker/scan-images.sh`; update `docs/image-scan.md`.
5. Rebuilt images change their content id: workspace containers are recreated on their next open, gateways and
   Verdaccio on the next start of SecureDev.

Size (J5.4, not changed): base 1.89 GB, base-tauri 2.83 GB. Candidates if it matters: mongosh's bundled Node
(~100 MB) and `/usr/share/doc` + man pages. Not done now: each needs a workspace re-test of every toolchain.

## Check

```sh
docker image ls 'securedev-base*'
docker run --rm --network none securedev-base:1 bash -c 'id; ls -l /usr/local/bin/mise; psql --version; mysql --version; redis-cli --version; mongosh --version; for t in git curl wget ssh sudo; do command -v $t >/dev/null && echo "FOUND $t" || echo "absent $t"; done'
```

Run the same check on `securedev-base-tauri:1`. Expected for both: `uid=1000(dev) gid=1000(dev)`, the mise
binary, the four client versions, and `absent` on every tool line. (`securedev-installer:1` has curl on purpose.)

Do not run `mise --version` / `mise version` on the server: that command always contacts
mise.jdx.dev to look for updates (no setting turns it off in 2026.10.1). Every other mise command
runs with `MISE_DISABLE_UPDATE_WARNING=1` and `MISE_AUTO_UPDATE=false` (set in the image and again by
SecureDev), and workspace containers also get `MISE_OFFLINE=1` and no network.
