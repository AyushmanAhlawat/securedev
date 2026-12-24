# Feature T — Pre-push test gate

Status: **BUILT** on `feature/t-test-gate` (together with the fix/browser-session changes BS-B1/BS-B2). Live checks
open (below). T-G1 (Java toolchain) is built; T-G2 (Gradle) is open.

## 1. Summary

| Part | What |
|---|---|
| Definition | `test:` section of `.securedev/services.yaml` (`commands` 1-10, `folder` optional, `timeoutMinutes` 1-60, default 10); without one, the build files suggest it (package.json with a real `test` script → `npm test`, Cargo.toml → `cargo test`, pom.xml → `mvn -q test`). PROPOSED after a connect and every default-branch push; CONFIRMED with project.settings.manage (`PUT /api/v1/projects/{id}/tests`, version + 1). Own tables (V11 `project_test_definitions`), so a test change never re-runs I3 setup. Commands with secret-looking values are refused (I3's rules). |
| Gate mode | `PUT …/tests/gate-mode` OFF / WARN / REQUIRED (V11 `project_test_settings`); OFF until a definition is confirmed, then REQUIRED unless chosen otherwise. Audited `TEST_GATE_MODE_CHANGED` (old -> new). |
| Runs | `POST /api/v1/workspaces/{id}/test-runs` (own workspace, project.code.write): commands one after another as dev in the workspace container (offline, packages through the gateway, services there), one time limit, log capped at 256 KB and followed live (written once a second), one run at a time, 1 per 10 s and 60 per hour; records HEAD, clean work tree and definition version. `GET …/test-runs` (gate + latest 10), `GET …/test-runs/{runId}` (with log). Runs interrupted by a restart become FAILED (RESTARTED); 20 kept per workspace. |
| Missing tool | Checked before running (`command -v`): FAILED with MISSING_TOOL and the program; npm/npx/node → node 22, pnpm 9, yarn 1, cargo → rust stable, java/javac → java 21, mvn → java 21 + maven 3.9 proposed under Toolchains; gradle → "no Gradle toolchain" (T-G2). A missing folder → MISSING_FOLDER. |
| Gate | Push and pull request check the branch tip: a PASSED run on exactly that commit, from a clean work tree, with the current definition. REQUIRED → 409 "Run the tests for this commit first" / "Tests failed for this commit" / "…still running"; WARN → allowed, `TEST_GATE_WARNING`; OFF → nothing. `project.tests.bypass` (not in DEVELOPER; OWNER/ADMIN have it) + `bypassReason` → allowed, `TEST_GATE_BYPASSED` with the reason (one line, 200 chars), alert to the project's settings managers; without the permission 403. |
| Audit / alerts | `TEST_DEFINITION_CONFIRMED`, `TEST_RUN_STARTED`, `TEST_RUN_PASSED`, `TEST_RUN_FAILED` (counts, sha7, status, duration — never commands or env), `TEST_GATE_BYPASSED`, `TEST_GATE_WARNING`. Alerts `TEST_FAILED` (the runner) and `TEST_GATE_BYPASSED` (settings managers). |
| Home | Projects show "tests passed/failed…" (my workspace's newest run); activity lists test runs. |
| Frontend | Workspace bottom tab "Tests" (run, gate for the current commit, runs per commit, live log with the copy limit); Changes panel "Test and push" (Ctrl/Cmd+Enter), Push/PR disabled with the server's reason when blocked, "Push without passing tests…" and a PR reason field only with the permission; project page "Tests" section (proposal, confirm, gate mode; read-only without the permission). |

## 2. Tests

| Test | What it covers |
|---|---|
| `TestGateDecisionTest` (6) | The gate matrix: OFF/WARN/REQUIRED × passed/failed/timed out/none/running/stale definition/dirty tree; bypass with and without reason and permission; audit texts; reason cleaning. |
| `TestDefinitionReaderImplTest` (3) | Valid sections and defaults, every problem (keys, counts, lines, folder, timeout, secrets — never values), detection from build files. |
| `ProjectTestProposalServiceImplTest` (4) | Test section wins; refused section with problems; detection or nothing; no mirror. |
| `WorkspaceTestRunnerDockerTest` (4, real Docker) | A tiny project: passing as dev with a live log, a failing command (number, exit code), time limit, output cap, missing tool (+ toolchain proposal; Java without), missing folder. |
| `TestGateApiTest` (5) | Tests section per role (owner, developer, viewer, non-member 404), validation, audits; runs (HEAD, clean tree, already running, hourly cap, logs only for the workspace's user, viewer 403); push and PR gate through real git in every situation; bypass (developer 403, owner with reason), WARN, OFF; toolchain proposal; Home's last result. |
| `AlertsApiTest` (+1) | Test failure → the runner; bypass → settings managers, never the person who skipped. |
| O5 `CrossCompanyEndpointMatrixTest` | The six new endpoints: cross-company 404; B's definition, gate mode and run untouched. |
| `SchemaMigrationTest` / `LiveBaselineMigrationMysqlTest` | V11 on H2 and MySQL 26.7.0 (MEDIUMTEXT for the commands: MySQL's row size). |
| Vitest | Tests tab (run, runs, log copy limit, missing tool, no tests), Test and push (pass → push, fail → nothing, Ctrl/Cmd+Enter), bypass push and PR, project page Tests section per role. |

## 3. T-G1: Java toolchain (built)

| Part | What |
|---|---|
| Pinned lock | `resources/toolchain/pinned-tools.lock`: Temurin 17.0.21.1+2 and 21.0.13.1+2 (sha256) and Maven 3.9.16 (sha512), each for linux-x64 and linux-arm64, made by `mise lock`. SecureDev's exact versions: java 17.0.21 / 21.0.13, maven 3.9.16. The backend refuses to start if an entry lacks a platform's checksum. |
| Install | The installer writes the one entry (mise.toml with its specifier + mise.lock) into its staging `.lock` folder and runs `mise install <tool>` with `MISE_LOCKED=1`: a changed archive or another version is refused (checked: tampered checksum → failed). |
| Maven | The installed Maven's `conf/settings.xml` (SecureDev's): mirror `*` → `http://packages/maven2`, local repository `/home/dev/.cache/m2/repository` (the workspace cache). Workspaces get `JAVA_HOME` (the confirmed JDK) and `MVNW_REPOURL` (the wrapper downloads Maven through the gateway). |
| Gateway | `/maven2/` → repo.maven.apache.org over verified TLS, GET/HEAD only, cached (`maven-metadata.xml` 10 min, artifacts a year, 20 GB), no `.`/`..` segments, original path in the access log; jars become MAVEN package requests (groupId:artifactId) — V11 extends the ecosystem check. |
| Proposals | mise.toml/.tool-versions (`java = "temurin-21"` → 21, maven "3.9.16" → 3.9), then `.java-version`, `pom.xml` (→ java + maven 3.9; release ≤ 17 → 17, 18–21 → 21, none → 21), `build.gradle(.kts)` (→ java). Approved versions: java 17, 21; maven 3.9. |
| Tests | `JavaToolchainMavenDockerTest` (network, real Docker): locked installs, tampered checksum refused, a tiny JUnit 5 project's `mvn -q test` through the gateway then `mvn -o` offline, JAVA_HOME. `PackageGatewayDockerTest` (+1): Maven 200 / PUT 405 / dot segments 404 / logged. `JavaToolchainRulesTest` (5), `MavenPackageRequestPathTest`, spec factory (+2: locked mode, JAVA_HOME/MVNW_REPOURL), runner (Java proposals, Gradle message). |

## 4. Gaps

| ID | Description |
|---|---|
| T-G2 | No Gradle toolchain: its distribution is ~130 MB and the Gradle wrapper downloads from services.gradle.org, which workspaces cannot reach. Needs a Gradle distribution proxy in the gateway (or a pinned Gradle) — later, if a project needs it. |

## 5. Live checks (open)

Need a restarted backend (V11; the package gateway is recreated from the rebuilt image at start). payflow (Maven) can
now be used: confirm java 21 + maven 3.9 under Toolchains, then `./mvnw -q test` or `mvn -q test` as the test command.
- Owner: project page → Tests → use the proposal / enter `npm test` → Confirm; gate Required.
- Developer (linked GitHub): edit, commit → Push disabled "Run the tests for this commit first" → Test and push → Tests tab follows the log → pushed.
- A failing test → nothing pushed, bell "Tests failed…"; owner pushes with a reason → owners' bell, audit entry.
