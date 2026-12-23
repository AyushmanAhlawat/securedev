---
name: securedev-test-gate
description: "Run the checkpoint gate: full tests, leak scan and live-objects check."
---

# SecureDev test gate

Run from `backend/`. Use the scratchpad for snapshots and the log. The full run takes several minutes:
run it in the background and report when it finishes.

1. **Snapshot live objects (before):**
   ```
   { docker ps -a --filter label=managed-by=securedev --format 'container {{.ID}} {{.Names}} {{.CreatedAt}} {{.State}}';
     docker network ls --filter label=managed-by=securedev --format 'network {{.ID}} {{.Name}}'; } | sort > <scratch>/before.txt
   ```
2. **Full suite:** `./mvnw clean test -Dsecuredev.build.dir=target-gate > <scratch>/gate.log 2>&1`. Always into
   `target-gate/` (surefire reports in `target-gate/surefire-reports/`), never `target/`: the dev backend runs from
   `target/classes`. Every other build or test run of Claude's uses the same `-Dsecuredev.build.dir=target-gate`.
   The main run excludes tests tagged `network` (`-DexcludedGroups=network`: package-gateway Docker tests that need
   npm and crates.io); run them next with `./mvnw surefire:test -Dsecuredev.build.dir=target-gate -Dgroups=network`
   and report them on their own line. A network-only failure is reported as such (re-run once), not as a code failure.
3. **Record** the last `Tests run: N, Failures: F, Errors: E, Skipped: S` line and `BUILD SUCCESS/FAILURE`;
   list every `<<< FAIL` test by name (never paste file contents or secrets).
4. **Leak scan** of the test log, counts only (`grep -c`), never print matching lines:
   `ghs_`, `ghp_`, `BEGIN .*PRIVATE`, `JSESSIONID`, `Bearer `, `test-token`, `preview-open?ticket=`,
   `securedev_preview=`, `X-SecureDev-Preview-Key: `, `MONGO_URI=`, `app-dev-only`, plus the secret test values
   and file/command contents used by the feature's tests. Every count must be 0.
   Feature O (sign-in secrets): `SDSESSION=`, `XSRF-TOKEN=`, `otpauth://`, `secret=`, `argon2id`, `recoveryCodes`,
   `verification code is`, `sign-in code is`, `reset-password?token=`, `"ticket":"`, `invite?token=`, and the test
   TOTP key (`securedev.auth.totp-key` from `src/test/resources/application.properties`, read into a variable and
   passed to `grep -c -F`, never printed).
5. **Snapshot again** (same command → `after.txt`) and `diff before.txt after.txt`: must be identical.
6. **No test leftovers:** `docker ps -a` and `docker network ls` names containing `itest` must be 0.
7. **Report in one short block:** tests run / failures / errors / skipped (and the previous count), the leak scan
   (all 0, or which pattern), live objects identical (count), leftovers 0, BUILD result. On any failure: stop,
   name the failing tests and the first assertion message, and do not continue to the checkpoint.
