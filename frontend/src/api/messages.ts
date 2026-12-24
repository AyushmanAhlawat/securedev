import { api } from "@/api/client";

/** Feature M. Levels: CRITICAL (system, owner incident broadcast), IMPORTANT (messages.important), INFO (anyone). */
export type MessageLevel = "CRITICAL" | "IMPORTANT" | "INFO";
export type MessageAudience = "COMPANY" | "PROJECT" | "USERS";
export type InboxTab = "ALL" | MessageLevel;

/** One keyset page: pass nextCursor back for the next one (null = the end). */
export type CursorPage<T> = { items: T[]; nextCursor: string | null };

export type Sender = { userId: number; name: string | null };

/** A row of the inbox: a system alert (kind SYSTEM) or a message. */
export type InboxItem = {
  itemId: number;
  kind: "SYSTEM" | "MESSAGE";
  level: MessageLevel;
  title: string;
  body: string | null;
  /** A page of the app (never a file path). */
  link: string | null;
  projectId: number | null;
  messageId: number | null;
  sender: Sender | null;
  audience: MessageAudience | null;
  createdAt: string;
  read: boolean;
  /** The project's anti-leak settings for a project item; null = the app's defaults (appConfig.messages). */
  copyLineLimit: number | null;
  watermark: boolean | null;
};

export type Message = {
  messageId: number;
  level: MessageLevel;
  audience: MessageAudience;
  projectId: number | null;
  subject: string;
  body: string | null;
  sender: Sender | null;
  createdAt: string;
  copyLineLimit: number | null;
  watermark: boolean | null;
};

export type UnreadCounts = { all: number; critical: number; important: number; info: number };

export type ComposeOptions = {
  companyLevels: MessageLevel[];
  projectLevels: MessageLevel[];
  projects: { projectId: number; name: string; levels: MessageLevel[] }[];
  /** higherRank: INFO only; remainingToday: how many more today until they answer (null = no limit). */
  recipients: { userId: number; name: string | null; role: string; levels: MessageLevel[]; higherRank: boolean; remainingToday: number | null }[];
};

export type SendMessage = {
  level: MessageLevel;
  audience?: MessageAudience;
  projectId?: number;
  userIds?: number[];
  subject: string;
  body?: string;
  /** Answer a received message: it goes back to its sender. */
  replyToMessageId?: number;
};

export type Mutes = { projectIds: number[]; senderIds: number[] };

function pageQuery(cursor: string | null, size: number, extra: Record<string, string> = {}) {
  const params = new URLSearchParams({ ...extra, size: String(size) });
  if (cursor) params.set("cursor", cursor);
  return `?${params.toString()}`;
}

export const messagesApi = {
  inbox: (tab: InboxTab, cursor: string | null, size: number, signal?: AbortSignal) =>
    api.get<CursorPage<InboxItem>>(`/api/v1/messages/inbox${pageQuery(cursor, size, { tab })}`, signal),
  sent: (cursor: string | null, size: number, signal?: AbortSignal) =>
    api.get<CursorPage<Message>>(`/api/v1/messages/sent${pageQuery(cursor, size)}`, signal),
  channel: (projectId: number, cursor: string | null, size: number, signal?: AbortSignal) =>
    api.get<CursorPage<Message>>(`/api/v1/projects/${projectId}/channel${pageQuery(cursor, size)}`, signal),
  conversation: (userId: number, cursor: string | null, size: number, signal?: AbortSignal) =>
    api.get<CursorPage<Message>>(`/api/v1/messages/conversations/${userId}${pageQuery(cursor, size)}`, signal),
  unreadCounts: (signal?: AbortSignal) => api.get<UnreadCounts>("/api/v1/messages/unread-counts", signal),
  markRead: (itemId: number) => api.post<UnreadCounts>(`/api/v1/messages/inbox/${itemId}/read`),
  markTabRead: (tab: InboxTab) => api.post<UnreadCounts>(`/api/v1/messages/inbox/read?tab=${tab}`),
  composeOptions: (signal?: AbortSignal) => api.get<ComposeOptions>("/api/v1/messages/compose-options", signal),
  send: (message: SendMessage) => api.post<Message>("/api/v1/messages", message),
  mutes: (signal?: AbortSignal) => api.get<Mutes>("/api/v1/messages/mutes", signal),
  mute: (kind: "project" | "sender", targetId: number) => api.put<Mutes>(`/api/v1/messages/mutes/${kind}/${targetId}`),
  unmute: (kind: "project" | "sender", targetId: number) => api.delete<Mutes>(`/api/v1/messages/mutes/${kind}/${targetId}`),
};
