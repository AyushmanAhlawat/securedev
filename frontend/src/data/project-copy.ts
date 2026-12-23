// Text and sections of the project page (/projects/:id).
import { PERMISSIONS } from "@/lib/permissions";

/**
 * The page's sections and who sees them: a member of the project (or not), holding a project permission (or not).
 * The same rules the server applies to each section's endpoint; the page only hides what would be refused.
 */
export const PROJECT_SECTIONS = [
  { id: "overview", label: "Overview", needsMembership: false, permission: null },
  { id: "access", label: "Members & folders", needsMembership: false, permission: PERMISSIONS.projectMembersManage },
  { id: "build-files", label: "Build files", needsMembership: true, permission: null },
  { id: "toolchains", label: "Toolchains", needsMembership: true, permission: null },
  { id: "services", label: "Services", needsMembership: true, permission: null },
  { id: "preview", label: "App preview", needsMembership: true, permission: null },
  { id: "announcements", label: "Announcements", needsMembership: true, permission: null },
  { id: "audit", label: "Audit log", needsMembership: true, permission: PERMISSIONS.auditView },
] as const;

export type ProjectSectionId = (typeof PROJECT_SECTIONS)[number]["id"];

export const PROJECT_COPY = {
  loading: "Loading the project…",
  retry: "Try again",
  back: "Home",
  openWorkspace: "Open workspace",
  notMemberNote: "You're not a member of this project. You can manage who has access; join it to see its settings.",
  readOnlyNote: "Your role can view this project but not change it.",
  overview: {
    repository: "Repository",
    defaultBranch: "Default branch",
    access: "Your access",
    workspace: "Your workspace",
    commitsBehind: "Behind the default branch",
    members: "Members",
    unknown: "not known yet",
    wholeProject: "Whole project",
    folder: (folder: string) => `Folder ${folder}`,
  },
  access: {
    body: "Who can open this project and which folder each person sees.",
    manage: "Manage access",
  },
  buildFiles: {
    body: "Files at the root that folder members may read but never change (e.g. package.json).",
    empty: "No build files listed.",
    label: "Build files (one per line)",
    save: "Save build files",
    saving: "Saving…",
    saved: "Build files saved.",
  },
  toolchains: {
    body: "The tool versions every workspace of this project uses.",
    empty: "No toolchains confirmed yet.",
    proposed: "Proposed from the repository",
    ready: "Ready",
    notReady: "Not installed yet",
    tool: "Tool",
    version: "Version",
    tauri: "Tauri desktop build image",
    save: "Confirm toolchains",
    saving: "Saving…",
    saved: "Toolchains saved.",
    useProposed: "Use the proposed versions",
    none: "None",
  },
  services: {
    body: "Databases and other services every workspace starts, the setup commands and the run commands.",
    confirmed: (version: number | undefined) => `Confirmed${version ? ` (version ${version})` : ""}`,
    proposed: "Proposed, waiting for confirmation",
    none: "No services confirmed yet.",
    services: "Services",
    setup: "Setup commands",
    run: "Run commands",
    envKeys: "Environment variables",
    problems: "Problems to fix before confirming",
    confirm: "Confirm the proposal",
    confirming: "Confirming…",
    confirmed_: "Services confirmed. Workspaces pick them up when they next start.",
    importCompose: "Propose from docker-compose",
    importing: "Reading…",
    imported: "A proposal was made from the compose file.",
    status: "Status in your workspace",
    noStatus: "Your workspace isn't running.",
  },
  preview: {
    body: "Lets members open their running app in the browser through SecureDev. Off by default.",
    on: "App preview is on.",
    off: "App preview is off.",
    turnOn: "Turn on",
    turnOff: "Turn off",
    saving: "Saving…",
  },
  announcements: {
    body: "Short notes for everyone in the project. They show under Updates on Home.",
    empty: "No announcements yet.",
    title: "Title",
    text: "Message",
    category: "Category",
    post: "Post announcement",
    posting: "Posting…",
    posted: "Announcement posted.",
    delete: "Delete",
    confirmDeleteTitle: "Delete this announcement?",
    confirmDeleteBody: "It disappears from everyone's updates.",
    categories: [
      { value: "NOTICE", label: "Notice" },
      { value: "RELEASE", label: "Release" },
      { value: "BREAKING", label: "Breaking" },
    ],
  },
  audit: {
    body: "What happened in this project, newest first (latest 50).",
    empty: "Nothing recorded yet.",
    columns: { when: "When", what: "What", detail: "Detail" },
  },
  cancel: "Cancel",
};
