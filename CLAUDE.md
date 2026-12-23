# SecureDev – rules for Claude Code

## Scope (strict)
- Work ONLY inside `~/IdeaProjects/securedev/`.
- Do NOT read, list, search, or modify any file or folder outside this
  project without asking Ayushman first and getting an explicit "yes".
  This includes `~`, `~/Downloads`, `~/.ssh`, `~/.zshrc`,
  `~/IdeaProjects/pvtkey/` and other projects.
- Never open, print, copy, or summarise these files, even inside the project:
  `.env`, `*.pem`, `.mysql-readonly.cnf`, `.api-test-session*`. Use them only by passing them
  to commands (e.g. `curl -b "$(cat .api-test-session)"`), never echo them.
- Never commit, push, or create GitHub repos/PRs unless Ayushman asks.

## Accounts used for API testing (only these two)
| File | GitHub account | Role in SecureDev |
|---|---|---|
| `backend/.api-test-session` | AyushmanAhlawat | Project OWNER |
| `backend/.api-test-session-member` | secureDevUser1 | Invited MEMBER |
- Ayushman signs in in the browser and saves the session cookie as `SDSESSION=<value>` into these files
  (until O3: `http://localhost:8080/api/v1/github/connect`; then company sign-in with password + authenticator).
- Since O2 every write (POST/PUT/DELETE) needs CSRF: first `GET /api/v1/auth/csrf` to get the `XSRF-TOKEN` cookie,
  then send it as cookie AND as header `X-XSRF-TOKEN` (never print it).
- Do NOT try to sign in to GitHub yourself or use any other account.
- If a call returns 401, stop and ask Ayushman to refresh the session file.

## API testing
- Base URL: `http://localhost:8080`. Only call localhost; never call
  api.github.com or other external URLs directly.
- You may run any API call needed to test a feature (GET/POST/PUT/DELETE
  on `/api/v1/**`), plus `mvn test`, `mvn compile`, and read-only
  checks like `ls`/`cat` on files inside `backend/workspaces/`
  and `.git/config`.
- MySQL: read-only `SELECT`/`DESCRIBE` on database `secureDev` are OK.
  Ask before any `DELETE`, `UPDATE`, `DROP` or `INSERT`.
  - Read-only access (run from `~/IdeaProjects/securedev/`):
    `mysql --defaults-extra-file=backend/.mysql-readonly.cnf -e "SELECT ..."`.
  - Never `cat`, open, print or copy `backend/.mysql-readonly.cnf`; never put
    credentials in commands.
  - That user (`securedev_readonly`) has SELECT only; still ask before any write
    (writes are impossible with this user anyway).
- Do not modify Java source code while testing. Report bugs instead,
  with the request, status, and response body.
- Never print tokens, cookies, secrets or key contents in output.

## Reporting
- For each test: endpoint, account used, expected vs actual status, PASS/FAIL.
- End with a short summary table.
- Save reusable checks as scripts in `backend/api-tests/` only if asked.
## Code conventions
- Base package `com.securedev.backend`; one module (package) per domain.
- Interface + Impl; constructor injection only; domain-specific names (no generic "Manager/Helper/Util").
- Status columns are VARCHAR (enums stored as strings).
- Errors: `ResponseStatusException`, handled by `GlobalApiExceptionHandler`; fixed, safe messages
  (no paths, tokens, Docker or git internals).

## Feature names (use exactly these)
- A–K as in the plan; I = terminal; I2 = packages without internet (gateway/proxies); I3 = project services;
  I4 = app preview; C2 = create/rename/delete files + run setup again; T = pre-push test gate;
  J = hardening (all deferred follow-ups go to J unless Ayushman says otherwise);
  O = accounts, companies, roles (O1–O5).
- Frontend parts: "Frontend Part <n>" (Part 3 = the imported app, API module and auth pages).
- Then the rest of the frontend, then VPS deployment.

## How we work
- Think before coding: read the relevant architecture/plan and existing code first, then write the smallest
  correct change. No extra, speculative or unrelated code, no unused abstractions, no "might need later"
  options. If something seems missing from the plan, ask instead of adding it.
- One feature at a time, in parts. Checkpoints are reports only (gate + report, no commit); continue to the next
  step without waiting. STOP only at the end of the branch (final gate + final report) or where the prompt says so.
- After a disconnect or token limit: do not redo finished work. Check what exists (files, images, surefire
  reports) and continue from there.
- Bugs get IDs `<feature>-B<n>`, product gaps `<feature>-G<n>`; report them, don't silently work around them.
- Long commands (full test runs) may run in the background; report when they finish.
- If a rule blocks a step, STOP and report. Never work around a security rule.
- Read `docs/project-notes.md` when you need project history or decisions; read a `feature-x-status.md` only
  when working on that feature. Do not import these into CLAUDE.md.

## Git workflow
- Never commit on main. Each feature step gets its own branch from the latest main: `feature/<step>-<short-name>`
  (e.g. `feature/o3-roles-invites`), `fix/<short-name>` for bug fixes.
- Before creating a branch: the working tree must be clean and main up to date with origin/main (`git fetch`; if
  main is behind, tell Ayushman to run `git pull`; never pull yourself when there are local changes).
- One commit per branch, at the end: only when Ayushman says "commit" after the final report (secret check first).
  No commits at checkpoints.
- Never push, merge, rebase main or delete branches. When a step is finished, report the branch name, its commits and
  the exact commands to push it; Ayushman opens the pull request and merges it on GitHub.
- After Ayushman says "merged": switch to main, `git pull`, delete the local branch, create the next step's branch.
- Work found on the wrong branch: STOP and tell Ayushman; never move commits yourself.

## Security defaults
- Audit entries: counts, sizes, statuses and durations only. Never file content, command text, env values,
  headers, cookies or tokens.
- File-operation audits (save, create, rename, delete, discard, access denied on file operations) may record the
  workspace-relative path (capped at 256 characters, control characters stripped); never content. All other
  audits: no user file paths.
- New features that could expose code or open access are OFF by default per project and switched on by the
  owner (audited).
- Never print tickets, cookies, keys or preview URLs with tickets. When Ayushman needs one, give a command that
  copies it with `pbcopy` instead.
- Docker: only `securedev*` containers, networks and images (plus pulling approved images); read-only
  `docker exec` on `securedev-*` is fine. Ask before installing anything on the Mac.
- Tests must never touch the live `securedev*` containers/networks (own instance label + scheduling off in
  tests); test mounts go in their own temp folder.

## Frontend (when we start it)
- Build reusable, data-driven components: one component per UI pattern, configured by props (no copy-paste
  variants); shared building blocks in one components folder; pages only compose components.
- No hard-coded data, colours or text in components; use props, theme tokens and config.
