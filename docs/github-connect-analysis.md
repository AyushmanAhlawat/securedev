# GitHub connect flow: analysis and proposal (O4 Step A)

Status: **option A approved and built** (2026-12-23, see §6). Analysis written 2026-12-22 after both live paths got
stuck.
Times are UTC (local IST = UTC + 5:30). No codes, tokens, states or secrets appear here.

---

## 1. Evidence

### 1.1 Which code the running backend has

| Fact | Value |
|---|---|
| Backend process started (`mvn spring-boot:run`, from `target/classes`) | 17:56:19 UTC (23:26:19 IST) |
| `GithubOAuthServiceImpl.java` changed to use `GITHUB_APP_CLIENT_ID` | 17:56:46 UTC, **27 s after the start** |
| Classes rebuilt by my targeted test run | 17:58:29 UTC |
| Classes deleted and rebuilt again by the gate (`mvn clean test`) | until 18:03:22 UTC |
| Running process's log | your terminal (`/dev/ttys001`), not a file, so I cannot read it |
| Probe of `POST /onboarding/github/existing-url` to read the `client_id` prefix | not possible: `backend/.api-test-session` gives 401 (expired), so I stopped |

**Conclusion:** the backend running now was started **before** the App-client change, so it does **not** use `GITHUB_APP_CLIENT_ID`. It runs the earlier ("popup round") code:
- the existing-installation authorize address used `GITHUB_CLIENT_ID`, the legacy **OAuth App** ("Ov");
- every code exchange used the legacy OAuth App's id and secret.

Its startup also passed without the new "Iv" check, which only exists in the newer code.

**Process hazard (new finding):** my test gate runs `mvn clean test` in the same `backend/` folder the dev backend runs from. That deletes and rebuilds `target/classes` under a running JVM, which then loads any class it hasn't touched yet from a newer build. Live checks may therefore run on a mix of versions. See §5.6.

### 1.2 Connect attempts (from `audit_events`, which the callback writes)

| Time (UTC) | Backend | Callback reached? | Result | GitHub error category |
|---|---|---|---|---|
| 17:42:45 | old | sign-in (email code) | n/a | n/a |
| 17:43:03 | old | **yes** | `GITHUB_INSTALLATION_REFUSED: github error` | not recorded (old code logs only the exception class, in your terminal) |
| 17:44:44 | old | **yes** | refused: github error | not recorded |
| 17:45:42 | old | **yes** | refused: github error | not recorded |
| 17:57:24 | started 17:56 (still old code) | sign-in (email code) | n/a | n/a |
| 17:57:43 | same | **yes** | refused: github error | not recorded |

- The audit doesn't record which path an attempt took (gap; fixed in the proposal).
- An install attempt that ended on GitHub's settings page never reached the callback at all, so it left **no audit row**. That is case (b) below.
- To get the categories: search your backend terminal for `GitHub check failed` or `code exchange`. The old code prints only an exception class name there, nothing secret.

**Most likely cause of "github error":**
- **Install path, where GitHub did redirect back:** the code was issued for the GitHub App ("Iv"), but the old backend exchanged it with the OAuth App's credentials ("Ov"). GitHub rejects that exchange (normally `incorrect_client_credentials` or `bad_verification_code`), and that became `github-error`.
- **Existing-installation path:** the authorize page was the OAuth App's. Its token is not a GitHub App user token, so `GET /user/installations` refuses it, which also became `github-error`.

Both match "the backend wasn't restarted after the App-client change". The new code would have used the right client, but it has never run live.

### 1.3 Webhooks today (`github_webhook_deliveries`)

- **The tunnel (ngrok) was up:** deliveries arrived up to 17:58:42.
- **All 12 deliveries since 17:00 are `installation_repositories` events for one installation, 193261609** (DM Infotech's, on the personal account AyushmanAhlawat):
  - 17:11 removed spendlens, project disabled;
  - 17:41 added it back, project re-enabled (O4-B1);
  - **17:43:25, 17:44:27, 17:58:20, 17:58:42: repository selection changed** with no project affected.
- **No `installation` event (created, deleted or new_permissions_accepted) arrived for any account**, and there are **0** `GITHUB_WEBHOOK_UNKNOWN_INSTALLATION` audits. So **no new installation was created today**, and secureDevUser1 has no installation of the App.
- The 17:43, 17:44 and 17:58 saves changed the repository selection of the **AyushmanAhlawat personal-account installation**. GitHub lets only the account's owner configure a personal account's installation. So those "Install the GitHub App" attempts were made while GitHub in that window was signed in as **AyushmanAhlawat**, not secureDevUser1. That is case (e) leading into case (b).
- All deliveries resolved to **DM Infotech (company 1)** through `github_installations`; nothing was linked or changed for demo-company-1.
- spendlens (project 2) is still ACTIVE, and `github_installations` holds only DM Infotech's row.

---

## 2. GitHub's behaviour per case, and how today's flow reacts

What follows is GitHub's documented and observed behaviour as I know it. Items marked *(verify)* should be checked against GitHub's docs before building. I didn't fetch docs.github.com, because calling external URLs is outside my rules without your OK.

Settings today: "Request user authorization (OAuth) during installation" is **on**, so GitHub disables the Setup URL. "Any account" may install.

| Case | GitHub does | Today's flow |
|---|---|---|
| **a) New installation on an account** | After the user clicks Install, GitHub runs the user-authorization step and redirects to the App's **first Callback URL** with `code`, `installation_id`, `setup_action=install` and our `state`. | Works in principle with the new code: checks the state, swaps the code with the App client, checks `/user/installations`, links. Failed today only because of §1.1. |
| **b) Changing settings of an existing installation** | `/apps/<slug>/installations/new` on an account that already has the App opens that installation's **settings page**. Saving does **not** redirect: there is no `state`, no callback, and with user authorization on there is no Setup URL either. "Redirect on update" applies only to a Setup URL. GitHub sends an `installation_repositories` webhook if the selection changed. | Stuck. The window stays on GitHub. Our page polls `/me`, but only the callback can make `githubConnected` true, so it waits until the window is closed or 10 minutes pass. **Observed today.** |
| **c) A non-owner requests an org installation** | The member's click creates an **installation request**; nothing is installed. GitHub redirects with `setup_action=request` and **no `installation_id`** *(verify where: Setup URL or Callback URL when user authorization is on)*. When an org owner approves later, an `installation` / `created` webhook arrives with the **owner** as `sender`, not the requester. | A redirect without `installation_id` but with `state` is treated as the existing-installation path. That shows an empty or irrelevant list, `no-installations` or `choose`. Without a redirect, it's stuck like (b). Never linked. Nothing explains "waiting for your org's owner". |
| **d) User already authorized the App** | The authorize page redirects back **immediately**, with no consent screen, unless the App's permissions grew. | Fine. This is why the existing-installation path returns quickly. |
| **e) Installs on the wrong account** | The account picker lists every account the GitHub user may install on. The App may already be installed on the chosen one (b), or the user may be signed in to GitHub as someone else, which a separate Chrome profile doesn't prevent. | (b) if already installed. If new, we would **link that account's installation**, even a personal account, without the user seeing which account it was until afterwards. **Observed today:** saves went to AyushmanAhlawat's installation, which belongs to DM Infotech. Even a clean redirect would have ended in `linked-elsewhere`. |
| **f) Popup blocked or closed early** | n/a | Blocked: notice, no way forward without changing browser settings. Closed early: one last `/me` check, then stop. Because the proof needs the callback's one-time code, closing the window loses the attempt. |

### 2.1 A security gap in today's flow (O4-G1)

`GET /user/installations` with a user token lists every installation **where the user can access at least one repository** *(verify exact wording)*, not only the ones they administer. An org member with read access to one repository would see the org's installation and could link it to *their* company, if no other company had linked it first. The account owner never agreed to that.

Today's code (both paths) only checks "is it in the list". **Fix (in every option below):**
- **Personal-account installation:** `account.id` must equal the authenticated user's GitHub id.
- **Organization installation:** the user must be an **owner (admin) of the org**, checked with their token via `GET /user/memberships/orgs/{org}` (`role=admin`, `state=active`). This needs the App to request **Organization permissions → Members: read-only** *(verify)*. Orgs that already installed it must approve the new permission.

---

## 3. How do we know set-up is complete without GitHub redirecting back?

Today the only completion signal is our callback receiving `installation_id`. Cases (b), (c) and (e), plus a closed window, never produce it. Every option below replaces that with "ask GitHub what the user can install on or administer, and let them choose".

### Option A: authorize first, then poll `/user/installations` (server-held token)

1. The user clicks Connect GitHub. A window opens GitHub's **authorize** page for the GitHub App. That page always redirects back, instantly when already authorized (d).
2. The callback checks the state, swaps the code with the App client, and keeps the user token **in server memory only**:
   - at most 15 minutes, bound to company, SecureDev user and SecureDev session;
   - never written to the database, the HTTP session or a log, and never sent to the browser.
3. The onboarding page asks our server every few seconds. The server (cached, at most one GitHub call every 3 s per user) calls `GET /user/installations` and returns the installations the user may link, each marked available, used by another company, or not an admin.
4. Meanwhile the user installs or changes the App in the GitHub window. New installations (a) and existing ones (b) appear in the list whether or not GitHub redirects.
5. The user picks one. The server checks it again live (admin rule, not linked elsewhere), links it, and **discards the token**.

| Case | Result |
|---|---|
| a | appears within seconds of Install |
| b | the existing installation is listed straight away; changing settings isn't needed and the missing redirect doesn't matter |
| c | not listed until approved; the page shows "waiting for an organization owner" help; nothing wrongly linked |
| d | authorize returns immediately |
| e | each row shows the account (login, user or org) before linking; installations used by DM Infotech are shown but locked |
| f | blocked: same-tab fallback works, because nothing depends on the window; closed early: the list keeps working, and "Install on another account" reopens GitHub |

- **Security:**
  - state is signed and limited to 10 minutes, bound to company + user + mode, so replaying it elsewhere fails;
  - the token never reaches the browser and lives ≤15 min in one place, removed on link, cancel, sign-out, expiry and restart;
  - the link is checked again at choose time, with "linked elsewhere" as a database primary key plus a 409;
  - the admin rule (§2.1) blocks org members;
  - org approval is safe because nothing exists until an owner approves.
- **Costs:**
  - one in-memory store, not shared across nodes (fine on one VPS; the token is lost on restart, and the user just clicks Connect again);
  - GitHub API calls while polling, which is cheap: 5,000 per hour per user token, and we make at most 20 a minute for at most 15 minutes.

### Option B: webhook-driven

After authorize, record a pending connect (company, SecureDev user, GitHub user id, 10 min). Link when an `installation` (created) or `installation_repositories` webhook arrives whose `sender.id` is that GitHub user.

| Case | Result |
|---|---|
| a | works if webhooks arrive (ngrok locally, public URL in production) |
| b | **fails** unless the user changes the repository selection; an unchanged existing installation sends nothing |
| c | **fails**: the approving owner is the `sender`, not the requester |
| d | fine |
| e | links whatever the user installs, with no chance to choose; to be safe it would still need the user's token for the admin check |
| f | fine (window independent) |

- **Security:** relies on webhook signatures (in place) and the sender id. You still need the user's token for the admin rule, so you inherit A's token handling anyway.
- **Costs:** depends on the tunnel during development, can't explain (b) or (c), and webhook timing becomes onboarding UX.

### Option C: A + B

A as the primary signal. Webhooks only as a "check now" nudge (an `installation` event whose `sender.id` matches a pending connect cuts the 3-second wait) and for later changes. Later changes are already handled: suspend, delete, repositories removed or added (O4-B1).
- **Reliability:** same as A; webhooks only make it faster.
- **Cost:** A, plus a small sender-to-pending match. Webhooks never link anything on their own.

### Recommendation

**A, with webhooks kept only for what they already do.** Webhooks never link an installation; that is C without the nudge. The nudge saves at most 3 seconds and adds state and a dependency on the tunnel, so I'd add it only if the polling feels slow.

### GitHub App settings for A

| Setting | Now | Proposed | Why |
|---|---|---|---|
| Callback URL | `http://localhost:8080/api/v1/github/callback` | unchanged (must equal `GITHUB_REDIRECT_URI`) | authorize returns here |
| Request user authorization (OAuth) during installation | on | **off** | we already authorized first; turning it off frees the Setup URL |
| Setup URL | disabled | **`http://localhost:5173/onboarding/github/done?result=installed`** | after an install, GitHub sends the window to our page, which tells the main page to check now and closes; parameters GitHub adds are ignored and trusted for nothing |
| Redirect on update | n/a | **on** | after (b), the window also returns and closes |
| Organization permissions → Members | none | **read-only** *(verify)* | org-owner check (§2.1); org installations must approve the new permission |
| Webhook | on (ngrok) | unchanged | later changes only |

The Setup URL and "Redirect on update" are conveniences only. A works without them: the list fills by polling, and the user closes the window themselves.

---

## 4. Proposal (option A)

### 4.1 What the user sees

1. **Connect GitHub** (owner, step 1 of 3): one button, "Connect GitHub", and one line: "GitHub opens in a new window. You'll approve SecureDev, then install it on the account or organization that holds your code." No second option card.
2. Click: a GitHub window opens (authorize). The page shows **"Waiting for GitHub… Approve SecureDev in the GitHub window."**, plus "Reopen GitHub window" and "Cancel".
   - Popup blocked: "Your browser blocked the window. **Continue in this tab**", which works because nothing depends on the window.
3. GitHub approved (instant if already approved). The callback stores the token and sends the window straight to GitHub's account picker for installing the App. The page switches to **"Choose where SecureDev is installed"**, a live list refreshed every 3 s while the tab is visible. Each row shows the account login, personal or organization, and "all repositories" or "N selected". Rows can be:
   - **Use this one** (available);
   - locked, "already used by another SecureDev company";
   - locked, "you're not an owner of this organization".
   Below the list:
   - an empty list says "Install SecureDev on your account or organization in the GitHub window." with an **Install on another account** button (reopens GitHub's account picker);
   - a **Check again** button (asks now);
   - help: "Asked an organization owner to approve? It appears here after they approve. You can leave this page; Connect GitHub again later."
   - After an install or settings save, if the Setup URL is set, the GitHub window says "Done, you can close this window" and closes, and the list refreshes at once.
4. The user clicks **Use this one**. It's linked, the GitHub window closes if still open, and the page moves to **Choose repositories** (unchanged).
5. **Timeout:** after 15 minutes the token is gone and the list stops: "This took longer than 15 minutes. **Connect GitHub again**." No error, nothing lost. A sign-out mid-way also discards it.

The user is never stuck: every state has a visible next action (reopen, check again, install on another account, connect again, continue in this tab).

### 4.2 Endpoints (owner only; members still get 403; gate unchanged)

| Method | Path | Answer |
|---|---|---|
| POST | `/api/v1/onboarding/github/connect` | `{authorizeUrl}`: the App's authorize page with a signed state (10 min, company + user + SecureDev session, mode CONNECT). Starting again replaces any earlier connect. |
| GET | `/api/v1/github/callback?code&state` | State with mode CONNECT: check the state (and that it's the same SecureDev session), swap the code with the App client, keep the token (15 min). 302 to `https://github.com/apps/<slug>/installations/select_target`. Refusal: 302 to `…/onboarding/github/done?result=<code>`. No state: legacy sign-in (until O3). `installation_id`, if sent, is ignored. |
| GET | `/api/v1/onboarding/github/connect` | `{status: AUTHORIZING \| READY \| EXPIRED, expiresAt, githubLogin, installations: [{installationId, accountLogin, accountType, repositorySelection, linkable, reason: null \| LINKED_ELSEWHERE \| NOT_ADMIN}]}`. At most one GitHub call every 3 s per user (cached); 502 with a fixed message if GitHub fails (the page shows it and keeps polling). |
| POST | `/api/v1/onboarding/github/connect/installations/{installationId}` | Fresh check with GitHub (listed, admin rule, not linked elsewhere), then link; **token discarded**. 204 / 400 not listed / 403 not admin / 409 linked elsewhere / 410 expired. |
| DELETE | `/api/v1/onboarding/github/connect` | Cancel: token discarded. 204. |

### 4.3 Data kept

| What | Where | How long |
|---|---|---|
| Signed state | URL only (not stored) | 10 min |
| Pending connect: company, SecureDev user, session id, GitHub user id and login, **user token**, expiry, last GitHub call time, cached list | **server memory only** (`GithubConnectStore`, like `MfaTicketStore`); token wrapped so it never prints | ≤ 15 min; removed on link, cancel, sign-out, session end, restart |
| Linked installation | `github_installations` (unchanged) | permanent |

### 4.4 Audits (no tokens, codes or states)

- `GITHUB_CONNECT_STARTED`, no target.
- `GITHUB_CONNECT_AUTHORIZED`, target "GitHub user `<login>`".
- `GITHUB_INSTALLATION_LINKED`, unchanged: "installation #id (account)".
- `GITHUB_INSTALLATION_REFUSED`, target "`<path>`: `<reason>`", for example "callback: bad state", "callback: github error (incorrect_client_credentials)", "choose: not admin", "choose: linked elsewhere".
- Expiry and cancel are not audited (no security meaning; avoids noise).

### 4.5 Tests

- **Backend (GitHub mocked):**
  - state bound to company + user + session + mode; tampering, expiry and wrong session refused;
  - exchange uses the App client;
  - token never in the HTTP session, a response body or the log (leak scan pattern for the test token);
  - list: personal account (id match) linkable; org with admin linkable; org member not admin; linked elsewhere locked;
  - choose re-checks with GitHub, so an installation that disappeared gives 400 and a demoted admin gives 403;
  - 15-minute expiry gives 410; sign-out discards; cancel discards;
  - cached polling, no more than one GitHub call per 3 s;
  - legacy sign-in without state unchanged;
  - an `installation_id` on the callback is ignored;
  - gate still answers 403 throughout;
  - members get 403 everywhere.
- **Frontend (Vitest):**
  - one Connect button;
  - waiting, list, empty, locked rows, expired, blocked→same tab, GitHub failure shown while polling continues;
  - polling stops on link, cancel, expiry, hidden tab (resumes on focus) and unmount;
  - done-page message checks (kept).

### 4.6 What to remove from the current implementation

- **Backend:**
  - `GithubConnectService.completeInstall` and the `installation_id` branch of the callback;
  - mode INSTALL and EXISTING (one mode, CONNECT);
  - `POST /onboarding/github/install-url`, `/existing-url`, `GET` and `POST /onboarding/github/installations…` (replaced by `/connect…`);
  - `InstallationChoices` in the HTTP session;
  - `GithubOAuthService.verifyInstallationAccess`.
- **Frontend:**
  - the two option cards;
  - `useGithubConnect`'s `/me` polling (it polls `/connect` instead);
  - the separate installations page (the list lives on the Connect page).
- **Kept:**
  - the popup helper (window opening, message origin and source checks, `BroadcastChannel` fallback);
  - the done page;
  - the onboarding gate;
  - repository selection;
  - webhooks including O4-B1;
  - `GithubAppProperties` with the "Iv" startup check;
  - error-category logging.

### 4.7 Process fixes (independent of the option)

1. **Live checks run only on a backend started after the last gate.** I'll say so in every report. Better: the gate builds into its own folder so it never touches `target/` of a running backend. That's a small `pom.xml` change (`<directory>` from a property; the gate passes `-Dsecuredev.build.dir=target-gate`); needs your OK.
2. **Refresh `backend/.api-test-session`** (expired), so I can probe the running backend's behaviour directly next time.

---

## 5. Open questions for Ayushman

1. Approve option A (with webhooks unchanged and no nudge)?
2. OK to add the **Members: read-only** org permission to the App for the org-owner check (§2.1)? Alternatives: allow personal-account installations only for now, or accept any user who can see the installation (not recommended).
3. OK to turn **off** "Request user authorization during installation" and set the Setup URL plus "Redirect on update" as in §3?
4. OK for the gate to build into `target-gate` (`pom.xml` change)?
5. May I check the *(verify)* items against docs.github.com (read-only fetch of GitHub's documentation pages)?

---

## 6. Decisions (Ayushman, 2026-12-23) and what GitHub's docs say

**Decisions:**
1. Option A approved; webhooks never link anything.
2. O4-G1: add the org permission Members: read-only.
3. Change the App settings as in §3.
4. The gate builds into `target-gate/`.
5. Check the *(verify)* items against the docs.

**Verified on docs.github.com (read-only):**

| Item | What the docs say | Effect on the build |
|---|---|---|
| `GET /user/installations` | "installations … that the authenticated user has explicit permission (:read, :write, or :admin) to access", including "repositories that they can access through an organization membership" (rest/apps/installations) | O4-G1 is real: owner check required |
| Installation fields | `account` has `id`, `login`, `type`; `repository_selection` is `all` or `selected` | shown in the list; `type` other than User/Organization (e.g. Enterprise) is not linkable |
| Setup URL | "Bad actors can hit this URL with a spoofed installation_id … generate a user access token … and then check that the installation is associated with that user"; "Redirect on update" covers adding/removing repositories (about-the-setup-url) | the done page trusts nothing from GitHub's parameters; it only triggers a check |
| User authorization during installation | GitHub starts the web flow after install and redirects to the first callback URL with `code` (generating-a-user-access-token); not documented that it disables the Setup URL | we turn it off; a callback without our state only gets "check again" |
| Authorize / exchange | `redirect_uri` "must be a match to one of the URLs you provided as a Callback URL"; errors `incorrect_client_credentials`, `redirect_uri_mismatch` (`bad_verification_code` is listed for the device flow); tokens expire after 8 h; `prompt=select_account` exists | categories logged; token kept ≤15 min |
| `GET /user/memberships/orgs/{org}` | returns `role` (`admin`/`member`/`billing_manager`) and `state` (`active`/`pending`); 404 if not affiliated; needs organization **Members: read** with a user access token (permissions-required-for-github-apps) | owner = `admin` + `active`; 404 → not owner; 403 → permission not accepted yet |
| New permissions | "each account where the app is installed will need to approve the new permissions … Updated permissions won't take effect … until … approved"; the App keeps its current permissions meanwhile | an org that has not approved shows "an owner must accept SecureDev's updated permissions" |
| Org install requests | members can request; the owner is emailed and decides; redirect target not documented | nothing to link until approved; the page's help text says so |
| `installations/select_target` | not documented | the GitHub window goes to the documented `/apps/<slug>/installations/new` |
