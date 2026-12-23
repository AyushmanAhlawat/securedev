import { api } from "@/api/client";

export type ProjectAccessRequest = { projectId: number; access: "WHOLE" | "FOLDER"; folder?: string };

export type CreateInviteRequest = {
  email: string;
  role: string;
  customRoleId?: number | null;
  userAccountId?: number | null;
  projects: ProjectAccessRequest[];
};

export type Invite = {
  inviteId: number;
  email: string;
  role: string;
  customRoleId: number | null;
  roleName: string;
  status: "PENDING" | "EXPIRED" | "ACCEPTED" | "REVOKED";
  forExistingAccount: boolean;
  projects: { projectId: number; projectName: string | null; folder: string | null }[];
  invitedByName: string;
  createdAt: string;
  expiresAt: string;
  lastSentAt: string;
  acceptedAt: string | null;
};

export type InviteLookup = {
  companyName: string;
  companySlug: string;
  invitedByName: string;
  roleName: string;
  email: string;
  forExistingAccount: boolean;
};

/** Feature O3: invites. The token is only ever sent in request bodies (never in a URL the server receives). */
export const invitesApi = {
  create: (request: CreateInviteRequest) => api.post<Invite>("/api/v1/invites", request),
  list: (signal?: AbortSignal) => api.get<Invite[]>("/api/v1/invites", signal),
  resend: (inviteId: number) => api.post<Invite>(`/api/v1/invites/${inviteId}/resend`),
  revoke: (inviteId: number) => api.delete<void>(`/api/v1/invites/${inviteId}`),
  lookup: (token: string) => api.post<InviteLookup>("/api/v1/invites/lookup", { token }),
  accept: (token: string, name: string, password: string) =>
    api.post<{ companyName: string; companySlug: string }>("/api/v1/invites/accept", { token, name, password }),
};
