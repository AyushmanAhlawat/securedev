# Manual checks (need Ayushman's browser)

One list for a later session. Everything else is covered by automated tests; each item says what the tests already
prove, so only what needs a real browser, a real phone or real GitHub is left here.

## O3 roles and invites
- [x] Invite, accept, password + authenticator (Admin #4, Developer #5 with `src`) — done 23 Dec.
- [x] Withdraw an invite; its link says "withdrawn" — done 23 Dec.
- [x] Developer home: only payflow with `src`; no invite card, no Manage access; menu only Sign out — done 23 Dec.
- [x] Custom role "Team lead" created and given to #5 — done 23 Dec.
- [ ] Team lead's view: menu shows Invite/Members/Roles; only Viewer and Team lead offered; Roles form greys out what
      they lack (server refusals: `RolesAndMembersApiTest.aTeamLeadCannotRaiseThemselves…`).
- [ ] Owner's own role is read-only on Members (UI test covers it; quick visual check).
- [ ] Remove a member while their terminal is open → it closes at once (account #4). Needs the workspace UI (terminal)
      or a manual WebSocket; automated: `TerminalWebSocketApiTest.aRemovalCommittedByTheMemberService…`.
- [ ] **Re-invite DM Infotech's two accounts** (AyushmanAhlawat, secureDevUser1) from /settings/members → "Send invite"
      (they keep their projects); both accept, set a password and authenticator, and sign in with password + TOTP.
- [ ] **Then remove the legacy GitHub sign-in** (O3 Step 4): backend endpoints, `GITHUB_CLIENT_ID/SECRET`, the login
      link and `VITE_LEGACY_GITHUB_SIGNIN`; session files are then made by signing in through the app.

## Home (Part B) — after a backend restart (applies V8)
Automated: `HomeApiTest` (role matrix, other company, no paths), `AlertsApiTest` (routing per role, read/unread,
90 days), `NotificationFeedApiTest` (branch alerts), `home-page.test.tsx` (per role, bell, /alerts).
- [ ] Owner #3: Home shows payflow with member count and Manage access, Team and GitHub cards, Mine/Team activity.
- [ ] Admin #4: payflow shows "not a member" if not in it, else their role; payflow's announcements appear under
      Updates either way (Home-G2); bell count and dropdown.
- [ ] Team lead #5: payflow with `src`; no Team/GitHub cards; no Team activity tab.
- [ ] Change #5's role as owner → #5's bell shows "Your role is now …" within a minute; mark read, mark all read.
- [ ] Post a RELEASE announcement on payflow → it appears under Updates for #5 with the Release label; Mark all read.
- [ ] Open a workspace as #5, come back → Resume card points at it; commits behind shows after a push to `main`.
- [ ] /alerts: severity filter, Unread only, Load more (needs 30+ alerts), links open the right pages.
- [ ] Narrow window (phone width): Home columns stack, bell dropdown fits.

## Settings and project page (feature/settings-projects) — after a backend restart
Automated: `ProfileApiTest`, `CompanySettingsApiTest`, `GithubSettingsApiTest`, `ProjectOverviewApiTest` (role matrix:
every section's endpoint agrees with what the page shows), and the four `settings-*`/`project-page` UI tests.
- [ ] Profile: change name; change password in one browser → the other browser is signed out; bell shows
      "Your password was changed".
- [ ] Profile: new recovery codes with a real authenticator code; the same code a second time is refused.
- [ ] Profile: Link GitHub account with real GitHub (secureDevUser1) → back on Profile "linked"; then the old
      "Sign in with GitHub" for that account is refused (O3-B2). Then Unlink with a real authenticator code → the bell
      shows "Your GitHub account was unlinked".
- [ ] Company (owner #3): change the time zone; the short name stays; a developer gets "can't change".
- [ ] GitHub (owner #3): installation shown; "Add or remove repositories on GitHub" opens GitHub; remove a repository
      there, Check again → its project is disabled and an alert links to Settings → GitHub; add it back → enabled.
- [ ] GitHub: Reconnect with the GitHub window (popup); with popups blocked the fallback goes through the onboarding
      result page.
- [ ] Project page /projects/3 as #3, #4, #5: tabs per role; post a RELEASE announcement; toggle App preview.
- [ ] Phone width: settings tabs, tables and the project tabs scroll, nothing overflows.

## C2 Part 3 — create, rename, delete, run setup again (after a backend restart; workspace containers are recreated
on their next open because securedev-base:1 was rebuilt with file helper v3)
Automated: `WorkspaceFileRenameDeleteApiTest`, `DockerWorkspaceFileHelperTest`, `WorkspaceWriteRaceProbeTest`
(rename/delete probes), `WorkspaceSetupRunnerImplTest` (pause), `DockerWorkspaceFileHelperChecksTest` (activity).
Needs the workspace UI or Postman until the IDE screen exists.
- [ ] Member (src): create a file and a folder, rename both, delete a file, delete a non-empty folder (409, then
      recursive); the changes list shows the deleted file.
- [ ] Member: rename/delete `src` itself and `package.json` → 403; owner may rename a root file.
- [ ] Run setup again while a commit is in progress → setup succeeds (never FAILED by the pause).
- [ ] Keep a file open/edited for > idle timeout without the terminal → the container is not stopped.
- [ ] Symlink attempt from the member terminal (canary in `backend/target/`, removed afterwards): a link to it inside
      `src` → read, save, rename and delete through it are refused or stay inside the workspace; the canary is unchanged.

## Workspace UI — W1 layout, explorer, editor (feature/workspace-ui)
Automated: `workspace-page.test.tsx` (opening states, explorer, tabs, save + conflict, read-only, file actions,
quick open, copy report), `copy-guard.test.ts`. Monaco itself (real editor, workers, copy interception) only runs in a
browser:
- [ ] Open payflow from Home as #5 (folder `src`): only `src` and the build files; `node_modules`/`.git` never shown.
- [ ] Syntax highlighting for .java/.ts/.json/.md; no network requests to any CDN (DevTools → Network, filter "monaco").
- [ ] Copy 5 lines works; 6 lines is refused with the message (project limit 5); right-click menu is absent; a
      selection can't be dragged out.
- [ ] Watermark shows name · company · time over the editor (and disappears if the owner turns it off).
- [ ] Ctrl/Cmd+S saves (no browser "save page"); edit the same file in the terminal first → conflict dialog with both
      versions; "Keep my version" / "Use the file as it is now".
- [ ] Ctrl/Cmd+P quick open; new file/folder, rename, delete (folder asks for "everything in it").
- [ ] A viewer (VIEWER role) sees no write buttons and can't type in the editor.
- [ ] Leaving the page with unsaved changes asks first.

## Workspace UI — W2 terminal, services, setup
Automated: `terminal-connection.test.ts` (URL, binary input, resize frame, close reason), `terminal-view.test.tsx`
(xterm stand-in: output, close reason, reconnect with a new ticket, refused ticket), panel tests in
`workspace-page.test.tsx`. Real xterm and the WebSocket (through Vite's `ws: true` proxy) need a browser:
- [ ] Terminal 1 opens by itself for #5; `ls`, `vim`, colours, resize the window → the shell reflows.
- [ ] Open Terminal 2 and 3; a 4th is not offered; closing a tab ends its shell; switching tabs keeps shells alive.
- [ ] Copy more lines than the project limit from the terminal → refused with the message; watermark over the terminal.
- [ ] As the owner, remove #5 from payflow while their terminal is open → it closes with the server's reason;
      Reconnect then fails with the server's answer.
- [ ] Leave the terminal idle past the idle timeout → "The terminal closed: Idle timeout." → Reconnect works.
- [ ] Services tab: payflow's mongo/redis running; a failing service shows its reason.
- [ ] Setup tab: last run's state and log; "Run setup again" runs, the log follows until it ends; a second click
      within a minute shows the server's wait message.

## Workspace UI — W3 changes and git
Automated: `unified-diff.test.ts` (rebuilding the committed version from the diff), W3 tests in
`workspace-page.test.tsx`. Real git and GitHub need the live check (DM test repo, ask before pushing):
- [ ] Edit, save → Changes (1); compare shows last commit vs now in Monaco; copy over the limit refused there too.
- [ ] A new file and a deleted file compare correctly; a binary file shows as text.
- [ ] Changes list is read on opening the tab, after save/discard/commit and on window focus — not every few seconds
      (DevTools → Network).
- [ ] Discard one file (confirm) → the editor shows the committed version again.
- [ ] New branch `fix/…`, commit with a message, Push, Open pull request → the link opens the PR on GitHub.
- [ ] Commit on `main` → `main` moves on → "main was updated → Update now" → merged; with an uncommitted change →
      "Commit your changes first"; same line changed on both sides → conflict dialog lists the file, nothing changed.

## Workspace UI — W4 preview and packages
Automated: W4 tests in `workspace-page.test.tsx` (new tab gets the one-time address directly, never shown; blocked
tab; states and hint; close; port check; preview off; packages for audit.view; project page → workspace).
- [ ] Owner turns App preview on for payflow; #5 runs `npm run dev -- --host 0.0.0.0` → Preview tab lists the port →
      Open → the app loads in a new tab (address bar shows the preview origin, no ticket left in it).
- [ ] Start a server on 127.0.0.1 only → LOCALHOST_ONLY with the hint; close a preview → its tab stops working.
- [ ] Owner turns preview off → the tab says it is off; open previews close.
- [ ] Owner (audit.view): Packages tab shows this workspace's npm downloads after an `npm install`.
- [ ] Home Resume card and the project page's "Open workspace" both land on the workspace.

## Workspace polish — Step 2 (W-B1, autosave, saved view, cut)
Automated: `WorkspaceChangesAfterHelperSaveDockerTest` (real container + git), `EditorStateApiTest`,
`workspace-editor-monaco.test.tsx` (the real Monaco: Cmd+S, blocked cut, select-all/undo), autosave and view-state
tests in `workspace-page.test.tsx`. Needs a real browser:
- [ ] W-B1 live: edit a file, wait for "Saved" in the status bar → Changes lists it as M; the audit log has FILE_SAVED.
      (The API re-check could not run: `backend/.api-test-session` answered 401 — refresh it for the next live check.)
- [ ] Autosave: type, stop → "Saving…" then "Saved"; turn it off in the status bar → nothing saves until Cmd/Ctrl+S;
      the choice survives a reload; edit the file in the terminal meanwhile → conflict dialog.
- [ ] Reload the page → the same tabs, active file, cursor/scroll, sidebar and bottom tab come back; a file deleted in
      the terminal meanwhile is simply not reopened.
- [ ] Select more lines than the copy limit and press Cmd/Ctrl+X → nothing is removed, the message shows; select all +
      Delete works, Cmd/Ctrl+Z brings it back.

## Workspace polish — Step 3 (Anti-leak tab)
Automated: `AntiLeakApiTest` (roles, keys, bulk-read fields, changed-only audit), `AlertsApiTest` (alerts to members,
link to the tab), `WorkspaceFileReadLimiterImplTest` (per-project threshold/off), `ProjectOverviewApiTest` (tab ⇔
endpoint), project-page and workspace-page tests.
- [ ] Owner #3 on payflow → Anti-leak: set copy limit 3, watermark off, threshold 50 → Saved; #5's bell shows
      "Anti-leak settings of … changed" and opens the tab; the audit log lists only what changed.
- [ ] #5 (developer) sees the tab read-only; the five "always on" items with a lock; the two "coming later" disabled.
- [ ] With #5's workspace open in another tab: switch back to it → copying 4 lines is refused (limit 3), the
      watermark is gone; set limit 0 → "Copying is turned off".
- [ ] App preview switch in the tab still works (and #5 gets an alert both ways).

## O2 sign-in (still open)
- [ ] Wrong authenticator code is refused; five wrong passwords lock the account for 15 minutes.
- [ ] Sign in with a recovery code (works once).
- [x] Sign in with the email backup code — done 23 Dec (#4).
- [ ] Password reset by email link (works once, 30 minutes; signs out every session).

## O4 GitHub
- [x] Connect GitHub with secureDevUser1's installation, choose payflow — done.
- [ ] An organization installation: the org owner can link it; a plain member sees "you're not an owner".
