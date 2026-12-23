// Text for the onboarding pages (connect GitHub, choose repositories, invite your team, still being set up).

export const ONBOARDING_STEPS = [
  { id: "github", label: "Connect GitHub" },
  { id: "repositories", label: "Choose repositories" },
  { id: "invite", label: "Invite your team" },
] as const;

export type OnboardingStepId = (typeof ONBOARDING_STEPS)[number]["id"];

export const ONBOARDING_COPY = {
  github: {
    title: "Connect GitHub",
    subtitle: "GitHub opens in a new window. You approve SecureDev there, then install it on the account or "
      + "organization that holds your code. This page shows what you can connect as soon as GitHub knows it.",
    action: "Connect GitHub",
    pending: "Opening GitHub…",
    authorizing: "Waiting for GitHub… Approve SecureDev in the GitHub window.",
    reopen: "Reopen GitHub window",
    cancel: "Cancel",
    signedInAs: (login: string) => `GitHub account: ${login}. Not you? Sign out of GitHub in the GitHub window and connect again.`,
    listTitle: "Choose where SecureDev is installed",
    listLabel: "Installations you can connect",
    empty: "SecureDev is not installed on an account you own yet. Install it in the GitHub window, or use the button below.",
    installOnAnother: "Install on another account",
    checkAgain: "Check again",
    use: "Use this one",
    using: "Connecting…",
    notFoundHelp: "If the GitHub window shows 404, the App isn't public yet: the App owner must make it public "
      + "(GitHub → the App's settings → Advanced → Make public).",
    orgHelp: "Asked an organization owner to install SecureDev? It appears here once they approve. You can leave this "
      + "page and choose Connect GitHub again later.",
    expired: "This took longer than 15 minutes, so SecureDev stopped waiting. Nothing was connected.",
    again: "Connect GitHub again",
    blocked: "Your browser blocked the GitHub window.",
    inThisTab: "Continue in this tab",
    accountTypes: { User: "personal account", Organization: "organization" } as Record<string, string>,
    selection: { all: "all repositories", selected: "selected repositories" } as Record<string, string>,
    reasons: {
      LINKED_ELSEWHERE: "already used by another SecureDev company",
      NOT_OWNER: "you're not an owner of this account",
      ORG_PERMISSION_NOT_ACCEPTED: "an owner must accept SecureDev's updated permissions on GitHub",
      UNSUPPORTED_ACCOUNT: "this kind of account can't be connected",
    } as Record<string, string>,
  },
  done: {
    title: "Done, you can close this window",
    installed: "SecureDev continues in your other window.",
    continueHere: "Continue in this window",
  },
  repositories: {
    title: "Choose repositories",
    subtitle: "Each repository you choose becomes a project. You can add more later.",
    listLabel: "Repositories SecureDev can access",
    defaultBranch: "default branch",
    privateLabel: "private",
    alreadyConnected: "already a project",
    action: (count: number) => (count === 1 ? "Create 1 project" : `Create ${count} projects`),
    pending: "Creating projects…",
    loading: "Loading your repositories from GitHub…",
    emptyTitle: "No repositories yet",
    emptyBody: "The GitHub App cannot see any repository. Give it access to at least one repository on GitHub, then reload.",
    emptyAction: "Change access on GitHub",
    checkAgain: "Check again",
  },
  invite: {
    title: "Invite your team",
    subtitle: "Each person gets an email with a link. Choose their role and which projects (or folders) they can open. "
      + "You can always invite people later.",
    later: "Do this later",
    continue: "Continue to Home",
    pending: "Saving…",
  },
  pending: {
    title: "Your company is still being set up",
    body: "Ask your company's owner to connect GitHub and choose a repository. This page opens your projects as soon as that is done.",
    retry: "Check again",
  },
  /** Why Connect GitHub stopped (the result code GitHub's window passes on). */
  installErrors: {
    "bad-state": "That GitHub connection link expired or was started in another window. Please connect again.",
    "denied": "SecureDev was not approved on GitHub, so nothing was connected.",
    "not-permitted": "Only your company's owner can connect GitHub.",
    "not-signed-in": "Your session ended while you were on GitHub. Please sign in and connect again.",
    "github-error": "GitHub did not answer. Please try again in a moment.",
  } as Record<string, string>,
  installErrorFallback: "GitHub was not connected. Please try again.",
  checking: "Loading your company…",
  retry: "Try again",
};
