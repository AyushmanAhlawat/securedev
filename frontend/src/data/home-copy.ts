// Text for the signed-in home page, alerts and the bell.

export const HOME_COPY = {
  title: "Home",
  loading: "Loading your home…",
  retry: "Try again",
  signedInAs: (name: string) => `Signed in as ${name}`,
  resume: {
    eyebrow: "Resume where you left off",
    open: "Open workspace",
    lastActive: (when: string) => `last active ${when}`,
  },
  projects: {
    title: "Your projects",
    count: (count: number) => (count === 1 ? "1 project" : `${count} projects`),
    emptyTitle: "No projects shared with you yet",
    emptyBody: "When someone gives you access to a project, it appears here.",
    emptyManagerBody: "Connect a repository to create your first project.",
    wholeProject: "whole project",
    readOnly: "read-only",
    notMember: "not a member",
    behind: (count: number) => (count === 1 ? "1 commit behind" : `${count} commits behind`),
    upToDate: "up to date",
    tests: { RUNNING: "tests running", PASSED: "tests passed", FAILED: "tests failed", TIMED_OUT: "tests timed out" } as Record<string, string>,
    unread: (count: number) => `${count} new`,
    members: (count: number) => (count === 1 ? "1 member" : `${count} members`),
    manageAccess: "Manage access",
    inactive: "GitHub access stopped",
    roles: { OWNER: "Owner", MEMBER: "Member" } as Record<string, string>,
    workspace: {
      NONE: "no workspace", PREPARING: "preparing", READY: "ready", RUNNING: "running", STOPPED: "stopped", FAILED: "failed",
    } as Record<string, string>,
  },
  updates: {
    tab: "Updates",
    empty: "No updates from your projects yet.",
    markAllRead: "Mark all read",
    categories: { BREAKING: "Breaking", RELEASE: "Release", NOTICE: "Notice" } as Record<string, string>,
    defaultBranch: "Default branch",
    changedFiles: (inFolder: number | null, total: number | null) =>
      total === null ? "" : inFolder !== null && inFolder !== total ? `${inFolder} of ${total} files in your folder` : `${total} files changed`,
  },
  alerts: {
    tab: "Alerts",
    empty: "No alerts. You'll see changes to your access, sign-ins and project problems here.",
    markAllRead: "Mark all read",
    seeAll: "See all alerts",
  },
  activity: {
    title: "Recent activity",
    mine: "Mine",
    team: "Team",
    emptyMine: "Nothing yet. Your commits, pushes, pull requests and setups appear here.",
    emptyTeam: "No team activity yet.",
    types: {
      WORKSPACE_OPENED: "opened a workspace", COMMIT_CREATED: "committed", BRANCH_PUSHED: "pushed a branch",
      PULL_REQUEST_OPENED: "opened a pull request", WORKSPACE_SETUP_RERUN_REQUESTED: "ran setup again",
      TEST_RUN_PASSED: "ran the tests (passed)", TEST_RUN_FAILED: "ran the tests (failed)",
    } as Record<string, string>,
    you: "You",
  },
  admin: {
    teamTitle: "Team",
    members: (count: number) => (count === 1 ? "1 member" : `${count} members`),
    pending: (count: number) => (count === 1 ? "1 invite pending" : `${count} invites pending`),
    manageMembers: "Manage members",
    githubTitle: "GitHub",
    connected: "Connected",
    notConnected: "Not connected",
    projectCount: (count: number) => (count === 1 ? "1 project" : `${count} projects`),
    manageGithub: "GitHub settings",
  },
};

export const ALERTS_COPY = {
  title: "Alerts",
  subtitle: "Everything SecureDev told you in the last 90 days.",
  loading: "Loading alerts…",
  empty: "No alerts match.",
  bell: (count: number) => (count === 0 ? "Alerts, none unread" : `Alerts, ${count} unread`),
  bellTitle: "Alerts",
  markRead: "Mark read",
  markAllRead: "Mark all read",
  loadMore: "Load more",
  unreadOnly: "Unread only",
  severityAll: "All",
  severities: { INFO: "Info", WARNING: "Warning", CRITICAL: "Critical" } as Record<string, string>,
  open: "Open",
};

/** Relative time for lists ("5 min ago"); dates after a week. */
export function timeAgo(iso: string, now: number = Date.now()) {
  const seconds = Math.max(0, Math.round((now - new Date(iso).getTime()) / 1000));
  if (seconds < 60) return "just now";
  if (seconds < 3600) return `${Math.floor(seconds / 60)} min ago`;
  if (seconds < 86_400) return `${Math.floor(seconds / 3600)} h ago`;
  if (seconds < 7 * 86_400) return `${Math.floor(seconds / 86_400)} d ago`;
  return new Date(iso).toLocaleDateString();
}
