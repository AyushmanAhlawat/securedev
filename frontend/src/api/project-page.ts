import { api } from "@/api/client";
import type { HomeProject } from "@/api/home";

export type ProjectOverview = { project: HomeProject; permissions: string[] };

export type BuildFiles = { sharedProjectId: number; fileNames: string[]; updatedAt: string | null };

export type Toolchains = {
  confirmed: { tool: string; requestedVersion: string; exactVersion: string | null; installState: string }[];
  proposed: { tool: string; requestedVersion: string }[];
  tauriImageEnabled: boolean;
  toolchainReady: boolean;
  approvedVersions: Record<string, string[]>;
};

/** A services definition as the server shows it to this member (env values only to services.confirm holders). */
export type ServicesDefinition = {
  version?: number;
  source?: string;
  confirmedAt?: string;
  updatedAt?: string;
  services: { image: string; alias: string; port?: number; envKeys?: string[]; env?: Record<string, string>; init?: string }[];
  envKeys?: string[];
  env?: Record<string, string>;
  setup: string[];
  run: Record<string, { command: string; port: number }>;
  problems?: string[];
};

export type ProjectServices = { confirmed?: ServicesDefinition; proposed?: ServicesDefinition; approvedImages: string[] };

export type ServicesStatus = { definitionVersion?: number; services?: { alias: string; image: string; port: number; state: string; reason?: string }[] };

export type Announcement = { announcementId: number; sharedProjectId: number; category: string | null; title: string; body: string; createdAt: string };

/** A project's anti-leak settings as the server returns them (it decides what is editable, locked or coming). */
export type AntiLeakSettings = {
  copyLineLimit: number;
  watermarkEnabled: boolean;
  bulkReadDetectionEnabled: boolean;
  bulkReadThreshold: number;
  canEdit: boolean;
  alwaysOn: string[];
  comingLater: string[];
  updatedAt: string | null;
};

export type AntiLeakChange = Pick<AntiLeakSettings, "copyLineLimit" | "watermarkEnabled" | "bulkReadDetectionEnabled" | "bulkReadThreshold">;

/** Feature T: a test definition (the confirmed one has a version; a refused proposal has problems). */
export type TestDefinitionView = {
  commands: string[];
  folder: string | null;
  timeoutMinutes: number;
  version: number | null;
  source: "REPOSITORY" | "DETECTED" | "MANUAL" | string;
  confirmedAt: string | null;
  updatedAt: string | null;
  problems: string[] | null;
};

/** gateMode is what applies now; gateModeSetting is the choice (null: REQUIRED once a definition is confirmed). */
export type ProjectTests = {
  confirmed: TestDefinitionView | null;
  proposed: TestDefinitionView | null;
  gateMode: "OFF" | "WARN" | "REQUIRED" | string;
  gateModeSetting: string | null;
  canManage: boolean;
  canBypass: boolean;
};

export type TestDefinitionInput = { commands: string[]; folder?: string; timeoutMinutes: number };

export type AuditEvent = { auditEventId: number; auditEventType: string; actorUserAccountId: number | null; auditTargetDescription: string | null; occurredAt: string };

const base = (projectId: number) => `/api/v1/projects/${projectId}`;

/** The project page: each section is its own endpoint, served only to members allowed to see it. */
export const projectPageApi = {
  overview: (projectId: number, signal?: AbortSignal) => api.get<ProjectOverview>(`${base(projectId)}/overview`, signal),
  buildFiles: (projectId: number, signal?: AbortSignal) => api.get<BuildFiles>(`${base(projectId)}/build-files`, signal),
  saveBuildFiles: (projectId: number, fileNames: string[]) => api.put<BuildFiles>(`${base(projectId)}/build-files`, { fileNames }),
  toolchains: (projectId: number, signal?: AbortSignal) => api.get<Toolchains>(`${base(projectId)}/toolchains`, signal),
  saveToolchains: (projectId: number, toolchains: { tool: string; version: string }[], tauriImageEnabled: boolean) =>
    api.put<Toolchains>(`${base(projectId)}/toolchains`, { toolchains, tauriImageEnabled }),
  services: (projectId: number, signal?: AbortSignal) => api.get<ProjectServices>(`${base(projectId)}/services`, signal),
  confirmServices: (projectId: number, definition: Pick<ServicesDefinition, "services" | "env" | "setup" | "run">) =>
    api.put<ProjectServices>(`${base(projectId)}/services`, definition),
  importCompose: (projectId: number) => api.post<unknown>(`${base(projectId)}/services/import-compose`),
  servicesStatus: (workspaceId: string, signal?: AbortSignal) =>
    api.get<ServicesStatus>(`/api/v1/workspaces/${encodeURIComponent(workspaceId)}/services-status`, signal),
  preview: (projectId: number, signal?: AbortSignal) =>
    api.get<{ previewEnabled: boolean }>(`${base(projectId)}/preview-settings`, signal),
  setPreview: (projectId: number, previewEnabled: boolean) =>
    api.put<{ previewEnabled: boolean }>(`${base(projectId)}/preview-settings`, { previewEnabled }),
  announcements: (projectId: number, signal?: AbortSignal) => api.get<Announcement[]>(`${base(projectId)}/announcements`, signal),
  postAnnouncement: (projectId: number, announcement: { title: string; body: string; category: string }) =>
    api.post<Announcement>(`${base(projectId)}/announcements`, announcement),
  deleteAnnouncement: (projectId: number, id: number) => api.delete<void>(`${base(projectId)}/announcements/${id}`),
  tests: (projectId: number, signal?: AbortSignal) => api.get<ProjectTests>(`${base(projectId)}/tests`, signal),
  confirmTests: (projectId: number, definition: TestDefinitionInput) => api.put<ProjectTests>(`${base(projectId)}/tests`, definition),
  changeTestGateMode: (projectId: number, mode: string) => api.put<ProjectTests>(`${base(projectId)}/tests/gate-mode`, { mode }),
  antiLeak: (projectId: number, signal?: AbortSignal) => api.get<AntiLeakSettings>(`${base(projectId)}/anti-leak-settings`, signal),
  saveAntiLeak: (projectId: number, change: AntiLeakChange) => api.put<AntiLeakSettings>(`${base(projectId)}/anti-leak-settings`, change),
  auditEvents: (projectId: number, signal?: AbortSignal) => api.get<AuditEvent[]>(`${base(projectId)}/audit-events?limit=50`, signal),
};
