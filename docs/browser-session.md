# Browser session (fix/browser-session)

One pass, top to bottom. Each line: **do** → **you should see**. Reply with the line ids and "ok" or what you saw.
Windows: **A** owner (test3@gmail.com, Demo Company 1) · **B** private window, develop1@democompany.com (folder
`src`) · **C** your normal profile (DM Infotech). Mailpit: http://127.0.0.1:8025 (a tab in A).

Already checked by me (server side, live): session works; owner's workspace, changes, sync with the mirror,
services, GitHub installation (secureDevUser1, ACTIVE); preview listener on 8081 answers; webhooks reach this machine;
**W-B1 server path**: save README.md through the API → 200, Changes lists it MODIFIED, FILE_SAVED audited, discard
restores it. Fixed before the session: **BS-B2** (branch/commit/push/PR/update were impossible for password accounts —
no GitHub identity; now a clear "link your GitHub account first" with a link to Profile) and **BS-B1** (server
watermark text said "null" for them).

## 0. Before you start
- 0.1 Backend terminal: Ctrl+C, then `./mvnw spring-boot:run` (this branch's fixes). Vite reloads by itself.

## 1. B — develop1, still "Team lead"
- B1 Sign in at http://localhost:5173 (password + authenticator) → Home shows payflow with folder `src`.
- B2 Open the account menu → Invite, Members and Roles are there.
- B3 Members → open the role choice of a member → only Viewer and Team lead are offered.
- B4 Roles → open "Team lead" → the permissions you don't have yourself are greyed out.
- B5 Open the payflow workspace → "Read-only" badge; only `src` and the root build files; no terminal.

## 2. A — owner
- A1 Sign in → Home.
- A2 Settings → Members → change develop1 to **Developer** → saved.
- A3 payflow → Anti-leak tab → copy limit **5**, watermark on, threshold **50** → Save settings → "Settings saved.";
  App preview → Turn on → "App preview is on."
- A4 payflow → Audit log → newest entry "copyLineLimit 10 -> 5, bulk-read threshold 200 -> 50" (nothing else).

## 3. B — develop1 as Developer
- B6 Bell (reload if needed) → "Your role is now Developer" and "Anti-leak settings of secureDevUser1/payflow
  changed" → clicking the latter opens the Anti-leak tab, read-only, five "always on" items with a lock.
- B7 Settings → Profile → Link GitHub account → sign in to GitHub as **secureDevUser1** → Profile shows it linked.
- B8 Open the payflow workspace → no Read-only badge; Terminal 1 opens by itself; Changes shows no "link your
  GitHub" hint.
- B9 DevTools → Network, filter "monaco", reload → every request goes to localhost (no CDN).
- B10 Open a `.java` file in `src` → syntax colours.
- B11 Type in it, stop typing → status bar "Saving…" then "Saved".
- B12 Sidebar → Changes → the file is listed with **M**; click it → side-by-side compare.
- B13 In the compare: select 6 lines, Cmd+C → refused with the message; 5 lines → copied.
- B14 In the editor: copy 5 lines → works; 6 lines → refused; right-click → no menu; drag a selection out → nothing.
- B15 Watermark (name · company · time) over the editor and over the terminal.
- B16 Terminal: `ls --color`, then `vim pom.xml` and `:q` → colours and vim work; resize the window → it reflows.
- B17 Terminal: `seq 1 20`, select 10 lines, Cmd+C → refused with the message.
- B18 Terminal: append a line to the open file (`echo "// x" >> <file>`); then type in the editor and Cmd+S →
  conflict dialog with both versions → "Use the file as it is now".
- B19 Reload the page → same tabs, active file and cursor, same sidebar and bottom tab.
- B20 Status bar → autosave off; type; close the browser tab → the browser asks first (stay); autosave back on.
- B21 Changes → New branch `session` → "Now on securedev/secureDevUser1/session" → message "Browser session" →
  Commit all → "Committed …" → Push → "Pushed … to GitHub" → Open pull request (title "Browser session") →
  "Pull request #… opened" → View on GitHub opens it.
- B22 On github.com (this window, secureDevUser1): edit on `main` the **same line** you committed in B21; commit.
- B23 Back in the workspace (focus it; up to 5 min) → banner "main was updated" → type in another file (it saves) →
  Update now → "Commit your changes first" → commit it → Update now → conflict dialog lists the file; nothing changed.
- B24 Terminal: `npx --yes http-server -p 5173 -a 0.0.0.0` → Preview tab lists 5173 → Open → the page loads in a new
  tab; the address bar shows `….preview.localhost:8081` and no ticket. Leave the workspace (and terminal) open.

## 4. A — owner, while B's workspace stays open
- A5 Anti-leak → copy limit **3**, watermark **off** → Save. → In B, click into the workspace window → watermark gone;
  copying 4 lines is refused.
- A6 Anti-leak → copy limit **0** → Save. → In B, focus the workspace → copying 1 line says copying is turned off.
- A7 payflow → Members & folders → remove develop1 while B's terminal is open → B's terminal closes at once with the
  server's reason; Reconnect is refused.
- A8 Add develop1 back with folder `src`; Anti-leak back to copy limit 5, watermark on.
- A9 Narrow the window to phone width → Home, Settings tabs, project tabs: nothing overflows sideways.
- A10 Settings → GitHub → Reconnect → GitHub opens in a popup and comes back connected.
- A11 Settings → GitHub → "Add or remove repositories on GitHub" → remove payflow → Check again → payflow disabled and
  an alert links to Settings → GitHub; add it back → Check again → enabled.

## 5. B — last steps for develop1
- B25 Profile → Unlink GitHub with a current authenticator code → bell "Your GitHub account was unlinked"; the
  workspace's Changes panel now shows the "link your GitHub account" hint, branch/commit/push are off.

## 6. A — O2 sign-in checks with the admin account (ayushman1898@gmail.com)
- A12 Sign out; sign in as the admin → Profile → New recovery codes with a current authenticator code → new codes
  shown (copy one); the same authenticator code a second time → refused.
- A13 Sign out; sign in with a wrong authenticator code → refused.
- A14 Sign in with the copied recovery code → signed in; sign out; the same recovery code again → refused.
- A15 Forgot password (demo-company-1 + admin email) → Mailpit mail → link → new password → done; the same link again
  → refused; sign in with the new password + authenticator → works.
- A16 Sign out; wrong password 5 times → then the right password → "locked" answer (15 minutes). (Last step.)

## 7. C — DM Infotech (your normal profile)
- C1 Sign in with GitHub (legacy) as AyushmanAhlawat → DM Infotech Home shows spendlens (needed for Part 3).
- C2 Open http://localhost:5173/projects/3 (Demo Company 1's payflow) → "not found", nothing of payflow shown.
