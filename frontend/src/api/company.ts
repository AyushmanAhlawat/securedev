import { api } from "@/api/client";

export type CompanyDetails = { name: string; businessType: string; country: string; timeZone: string; teamSize: string };

export type CompanySettings = CompanyDetails & { slug: string; createdAt: string };

/** Settings → Company (company.settings.manage). The slug is read-only. */
export const companyApi = {
  get: (signal?: AbortSignal) => api.get<CompanySettings>("/api/v1/company", signal),
  update: (details: CompanyDetails) => api.put<CompanySettings>("/api/v1/company", details),
};
