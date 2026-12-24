# Manual checks (need Ayushman's browser)

Everything that only a real browser, phone authenticator or real GitHub can show is in **`docs/browser-session.md`**
(one ordered pass, grouped by window). Removed from this list on 24 Dec because automated tests prove them: owner's
role read-only on Members, Home cards per role, Resume card, /alerts paging, password change signing out other
sessions, company settings per role, project tabs per role and announcements, C2 create/rename/delete/setup/symlink/
idle, quick open and file dialogs, viewer read-only, extra terminals, services and setup tabs, diff of new/deleted/
binary files, changes read on events only, discard, LOCALHOST_ONLY, preview off, packages tab, autosave/view-state
storage, blocked cut, preview alerts, the developer's read-only Anti-leak tab (see each feature's tests in the
`*-status.md` files and `isolation/`).

Done earlier: O3 invite/accept, withdraw, developer home, custom role (23 Dec); email backup code sign-in (23 Dec);
Connect GitHub with secureDevUser1's installation. W-B1 server path re-checked live through the API on 24 Dec.

## Not in the session
- [ ] **Feature M in a browser:** inbox tabs with many project channels on a narrow window (the strip scrolls, the page
      never widens); compose as a developer to the owner (INFO only, "N more today"), as a custom role with
      messages.important; mute a channel; copy over the limit in a message is stopped; `/alerts` lands on the inbox.
- [ ] **Re-invite DM Infotech, then delete the legacy sign-in** (#9, deferred 24 Dec). State on 24 Dec: both
      DM Infotech accounts (AyushmanAhlawat, secureDevUser1) are INVITED without password/authenticator; the first
      re-invites went to Demo Company 1 by mistake. Steps: legacy GitHub sign-in as AyushmanAhlawat (header must say
      DM Infotech) → Members → invite both emails → accept in Mailpit (password + authenticator) → sign in once each
      → tell Claude "accounts ready". Then: delete `/api/v1/github/connect` and the no-state branch of `/callback`,
      the OAuth-App credentials, the frontend link and `VITE_LEGACY_GITHUB_SIGNIN`, the legacy tests; remove
      `SECUREDEV_LEGACY_GITHUB_SIGNIN` (switch today: default false, production refuses true, local .env true).
- [ ] O4: an organization installation — the org owner can link it; a plain member sees "you're not an owner"
      (needs a GitHub organization).
