// Sample data for the home dashboard. Replace with API calls
// (GET /api/v1/projects, GET /api/v1/me/feed, audit events) when wiring the backend.
export type ProjectRow = {
  id: string;
  name: string;
  stack: string;
  role: "OWNER" | "MEMBER";
  scope: string;
  status: "ready" | "creating" | "failed";
  tests: "passed" | "failed" | "none";
  testsLabel: string;
};

export const PROJECTS: ProjectRow[] = [
  { id: "spendlens", name: "spendlens", stack: "Java 21 · Spring Boot", role: "OWNER", scope: "whole project", status: "ready", tests: "passed", testsLabel: "Tests passed" },
  { id: "erp-api", name: "erp-api", stack: "Node 22 · Express", role: "MEMBER", scope: "src/billing/", status: "creating", tests: "none", testsLabel: "Not run yet" },
  { id: "hms-web", name: "hms-web", stack: "React · TypeScript", role: "MEMBER", scope: "whole project", status: "ready", tests: "failed", testsLabel: "2 tests failed" },
];

export type FeedItem = { id: number; kind: "BREAKING" | "RELEASE" | "NOTICE"; project: string; when: string; title: string; body: string; unread: boolean };

export const FEED: FeedItem[] = [
  { id: 1, kind: "BREAKING", project: "erp-api", when: "2h ago", title: "Node 22 required from Monday", body: "Your workspace image updates on next open. Run your tests once after it does.", unread: true },
  { id: 2, kind: "RELEASE", project: "spendlens", when: "5h ago", title: "v1.4: payments moved to /billing", body: "Rebase your branch on main before your next push.", unread: true },
  { id: 3, kind: "NOTICE", project: "hms-web", when: "Yesterday", title: "Test gate now needs 70% coverage", body: "Pushes below the floor are blocked. Check the Tests panel for your number.", unread: true },
  { id: 4, kind: "RELEASE", project: "spendlens", when: "3 days ago", title: "v1.3: audit export for owners", body: "No action needed for members.", unread: false },
];

export type Activity = { id: number; what: string; detail: string; when: string; tone: "ok" | "bad" | "action" | "context" };

export const ACTIVITY: Activity[] = [
  { id: 1, what: "Tests passed", detail: "spendlens · f-test · 55/55 · 1m 12s", when: "10 min ago", tone: "ok" },
  { id: 2, what: "Pushed", detail: "spendlens · securedev/AyushmanAhlawat/f-test", when: "10 min ago", tone: "action" },
  { id: 3, what: "Tests failed", detail: "hms-web · login-fix · 2 failing", when: "Yesterday", tone: "bad" },
  { id: 4, what: "Pull request opened", detail: "spendlens · f-test → main", when: "Yesterday", tone: "context" },
];
