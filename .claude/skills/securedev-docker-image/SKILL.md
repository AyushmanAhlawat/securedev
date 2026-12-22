---
name: securedev-docker-image
description: "Rules for changing SecureDev Docker images."
---

# SecureDev Docker image rules

- Base images pinned by digest (`FROM image@sha256:…`); to update, resolve the new digest and review the change.
- Every download pinned by version AND checksum, per architecture (arm64 / x64), verified in the build.
- Layer order: rarely-changing layers first (OS packages, pinned tools), frequently-changing ones last.
- Labels: `securedev.image=<name>` and the installed tool versions (e.g. `securedev.clients`).
- Runs as a non-root user; no setuid/setgid files; no `curl`, `wget`, `git`, `ssh` or `sudo` in workspace images.
- After every build, check offline (`--network none`, labelled throwaway container): required tools present,
  forbidden tools absent (one line per tool, "absent"), no setuid files.
- Update `docker/README.md` (what the image contains, how to build it, what changed).
- Rebuilding changes the image ID: workspace containers are recreated on their next open (the fingerprint
  includes the image content ID). Say so in the report.
- Docker commands only on `securedev*` images, containers and networks.
