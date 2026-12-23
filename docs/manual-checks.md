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

## O2 sign-in (still open)
- [ ] Wrong authenticator code is refused; five wrong passwords lock the account for 15 minutes.
- [ ] Sign in with a recovery code (works once).
- [x] Sign in with the email backup code — done 23 Dec (#4).
- [ ] Password reset by email link (works once, 30 minutes; signs out every session).

## O4 GitHub
- [x] Connect GitHub with secureDevUser1's installation, choose payflow — done.
- [ ] An organization installation: the org owner can link it; a plain member sees "you're not an owner".
