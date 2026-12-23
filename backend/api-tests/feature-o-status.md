# Feature O — Accounts, companies, roles (O1–O5)

Status: **BUILT; isolation-tested in O5.** Two bugs were found by the O5 tests and fixed (O5-B1, O5-B2).
Live re-checks are still open: the owner session file returned 401 (see `docs/manual-checks.md`).

## 1. Summary

| Part | Content |
|---|---|
| O1 | Flyway (V1 baseline of the live schema), companies, every table scoped by `company_id` (`TenantRepository`), company folders `data/<companyId>/<kind>`, Docker label `securedev.company`. Live since `5102224` (O1-B1..B3 fixed). |
| O2 | Accounts: sign-up → email code → company → authenticator (TOTP) → recovery codes; sign-in with company short name + email + password (Argon2id) + authenticator code; sessions (`SDSESSION`), password reset, CSRF (`XSRF-TOKEN` cookie + `X-XSRF-TOKEN` header) and CORS. |
| O3 | Roles: OWNER, ADMIN, DEVELOPER, VIEWER and custom roles; permissions per company and project; invites (token only in request bodies); members/roles/invites UI. O3-B1, O3-B2, O3-G4 fixed. |
| O4 | Onboarding gate, Connect GitHub (an installation belongs to one company), choose repositories; webhooks find the company via the installation. |
| O5 | Isolation tests: two full companies, every endpoint cross-company, Docker/folders/webhooks/tickets separation, enumeration hints, the A–K / I–I4 / C2 flows under the company sign-in. |

## 2. O5 tests (`backend/src/test/java/com/securedev/backend/isolation/`)

| Test | What it covers |
|---|---|
| `TwoCompanyFixture` | One company with a row of everything: owner, admin, developer, viewer, custom role + a member with it, invite, GitHub installation, project + members with a folder, workspace with files, container, setup run, service failure, package request, branch, announcement, alert, audit, sessions, editor settings, view state, anti-leak, preview, build-file and service settings. |
| `CrossCompanyEndpointMatrixTest` (2) | The endpoint list is read from Spring's handler mappings; the test fails for an endpoint missing from the matrix (or a matrix entry with no endpoint). Every endpoint with an id in the path, called with A's owner session against B's ids → **404, exactly the answer for an id that does not exist**; ids of B in a body (repository, installation) → the same refusal as a missing one; endpoints without a foreign id → 200 with none of B's words; afterwards every B table (by `company_id`) has the same row count, and B's settings, role, member role, sessions and alerts are unchanged. Positive control: B's owner reaches the same records. |
| `CompanySeparationTest` (4) | Company folders are disjoint for every kind; signed webhooks for B's installation (push, repositories removed, suspend) refresh/disable only B's project even when A has a repository of the same name, and write nothing of A; A's preview ticket and cookie are refused on B's preview origin; a terminal ticket carries its own company and workspace, single use, and B's ticket clean-up never drops A's. |
| `CompanyDockerSeparationDockerTest` (1, real Docker) | Two companies' workspace containers and internal networks made by the real spec factory, runtime and network service: each labelled with its company, mounting only its company folder (+ the shared read-only toolchain store), on its own network only; lookups by company never return the other's container; A's container can't mount B's folder or join B's network. |
| `CompanyEnumerationApiTest` (4) | Sign-in answers identically for another company's email, an unknown slug, an unknown email and a wrong password; password reset answers identically and mails only the right company's person; sign-up with an email used elsewhere looks like any other; slug checks need a verified sign-up and answer the same for a taken and a free slug before that. |
| `SignedInFeatureFlowsApiTest` (1) | The features re-checked under the company sign-in (password + authenticator → session cookie, CSRF, sign-out → 401), no stubbed user: A/O2 (sessions), B/D (connect repository, member with folder), C (explorer, read, save), K (If-Match save + stale 409, announcements, notifications, sync status, update from main), C2 (create, rename, folder, delete, setup log, run setup again), F (changes, branch, commit, push, pull request), G (signed push processed for the company's installation), H (anti-leak settings → policy, security event, audit log), I (terminal ticket, toolchains, build files), I2 (package requests), I3 (services), I4 (preview switch, previews). |

## 3. Bugs and gaps

| ID | Description | Fix |
|---|---|---|
| O5-B1 | `PermissionServiceImpl.projectDecision`: a role with `projects.manage` was allowed on **any** project id, even one of another company or none. Seen as `POST /api/v1/invites` with B's project id → 201 (an invite in A pointing at B's project; acceptance could not grant it, `grantFromInvite` filters by company). | `projects.manage` without membership now requires the project to exist in the caller's company; otherwise 404 "Project not found", the same as a missing id. |
| O5-B2 | `POST /api/v1/projects` told A that another company had connected a repository ("this repository's installation is not linked to it" vs "Install the SecureDev GitHub App…" for an unknown one). | One answer for both: "Install the SecureDev GitHub App on this repository and connect it to your company first". |
| O5-G1 | `GET /api/v1/companies/slug-availability` tells a verified sign-up whether a slug is taken (needed to choose a unique one). | By design: verified email first, 30 per minute per IP. Decide in J whether a CAPTCHA or a lower limit is wanted. |

## 4. Live checks (open)

The O2 browser checks and the W-B1 re-check need a fresh owner session (`backend/.api-test-session` returned 401);
they are listed in `docs/manual-checks.md`.
