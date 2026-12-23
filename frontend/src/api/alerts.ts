import { api } from "@/api/client";

export type AlertSeverity = "INFO" | "WARNING" | "CRITICAL";

export type Alert = {
  alertId: number;
  type: string;
  severity: AlertSeverity;
  title: string;
  body: string | null;
  /** A page of the app (never a file path). */
  link: string | null;
  projectId: number | null;
  createdAt: string;
  read: boolean;
};

export type AlertPage = { items: Alert[]; nextBeforeId: number | null };

export type AlertQuery = { beforeId?: number | null; limit?: number; unreadOnly?: boolean; severities?: AlertSeverity[] };

function queryOf({ beforeId, limit, unreadOnly, severities }: AlertQuery) {
  const params = new URLSearchParams();
  if (beforeId) params.set("beforeId", String(beforeId));
  if (limit) params.set("limit", String(limit));
  if (unreadOnly) params.set("unreadOnly", "true");
  severities?.forEach((severity) => params.append("severity", severity));
  const text = params.toString();
  return text ? `?${text}` : "";
}

/** My alerts: the bell, Home and /alerts. */
export const alertsApi = {
  list: (query: AlertQuery = {}, signal?: AbortSignal) => api.get<AlertPage>(`/api/v1/me/alerts${queryOf(query)}`, signal),
  unreadCount: (signal?: AbortSignal) => api.get<{ unreadCount: number }>("/api/v1/me/alerts/unread-count", signal),
  markRead: (alertId: number) => api.post<{ unreadCount: number }>(`/api/v1/me/alerts/${alertId}/read`),
  markAllRead: () => api.post<{ unreadCount: number }>("/api/v1/me/alerts/read-all"),
};
