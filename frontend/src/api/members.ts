import { api } from "@/api/client";

export type Member = {
  userAccountId: number;
  displayName: string | null;
  email: string | null;
  githubLogin: string | null;
  role: string;
  customRoleId: number | null;
  roleName: string;
  status: "INVITED" | "ACTIVE";
  lastSignInAt: string | null;
  projectCount: number;
  you: boolean;
};

/** Feature O3: the company's members. */
export const membersApi = {
  list: (signal?: AbortSignal) => api.get<Member[]>("/api/v1/members", signal),
  changeRole: (userAccountId: number, role: string, customRoleId: number | null) =>
    api.put<Member>(`/api/v1/members/${userAccountId}/role`, { role, customRoleId }),
  remove: (userAccountId: number) => api.delete<void>(`/api/v1/members/${userAccountId}`),
};
