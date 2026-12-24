// App settings from Vite env values (VITE_*), never secrets. Defaults keep development working out of the box.
const env = import.meta.env;

export const appConfig = {
  /**
   * Temporary: today's GitHub sign-in (Feature A) stays reachable until O2 replaces it. Set
   * VITE_LEGACY_GITHUB_SIGNIN=false to hide it; the link and this flag go away in O2.
   */
  legacyGithubSignIn: env.VITE_LEGACY_GITHUB_SIGNIN !== "false",
  legacyGithubSignInUrl: "/api/v1/github/connect",
  routes: {
    signIn: "/login",
    signInVerify: "/login/verify",
    signInConfirmEmail: "/login/confirm-email",
    signUp: "/signup",
    verifyEmail: "/signup/verify-email",
    companyDetails: "/signup/company",
    authenticator: "/signup/authenticator",
    signInAuthenticator: "/login/authenticator",
    forgotPassword: "/forgot-password",
    resetPassword: "/reset-password",
    home: "/home",
    onboardingGithub: "/onboarding/github",
    onboardingGithubDone: "/onboarding/github/done",
    onboardingRepositories: "/onboarding/repositories",
    onboardingInvite: "/onboarding/invite",
    onboardingPending: "/onboarding/pending",
    onboardingPrefix: "/onboarding",
    workspace: "/workspace",
    settingsMembers: "/settings/members",
    /** Feature M: the old /alerts page now opens the inbox (system alerts are part of it). */
    alerts: "/alerts",
    inbox: "/inbox",
    settingsProfile: "/settings/profile",
    settingsCompany: "/settings/company",
    settingsGithub: "/settings/github",
    project: "/projects",
    settingsRoles: "/settings/roles",
    inviteAccept: "/invite/accept",
    inviteAuthenticator: "/invite/authenticator",
  },
  /** The permission that may connect GitHub and choose repositories (until O3: company owners). */
  githubManagePermission: "github.manage",
  projectsCreatePermission: "projects.create",
  /** The GitHub window of "Connect GitHub", and how often the page asks the server while it waits. */
  githubPopup: { width: 1000, height: 800, pollIntervalMs: 3000 },
  /** The bell asks for the unread count this often while the tab is visible (SSE/WebSocket later: J). */
  alertPollIntervalMs: 60_000,
  /** Every list (inbox, alerts, updates, activity, project channel): first page size and the panel's fixed height. */
  lists: { pageSize: 10, panelMaxHeight: "28rem" },
  /** Feature M: messages outside a project use these anti-leak defaults (a project's own settings win). */
  messages: { defaultCopyLineLimit: 10, defaultWatermark: true, subjectMaxLength: 160, bodyMaxLength: 4000 },
  /** Workspace page: how often a workspace being prepared is asked about; the editor's file size limit (server's too). */
  workspace: {
    preparePollIntervalMs: 2000,
    maxFileBytes: 5 * 1024 * 1024,
    /** Terminal tabs per workspace (the server refuses more anyway) and its WebSocket path (ticket authenticated). */
    maxTerminals: 3,
    terminalSocketPath: "/api/v1/terminal/ws",
    /** A running setup is asked about this often (it never runs git). */
    setupPollIntervalMs: 3000,
    /** Feature T: how often a running test run is read again (its live log; Test and push waits for it). */
    testPollIntervalMs: 1500,
    /** Autosave: this long after typing stops (one save at a time per file). */
    autosaveDelayMs: 1500,
    /** The view state (open tabs, positions, panels) is stored this long after it last changed. */
    viewStateDelayMs: 2000,
  },
} as const;
