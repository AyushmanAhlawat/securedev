import { ApiError, NetworkError } from "@/api/client";
import { Notice } from "@/components/ui/notice";
import { AUTH_MESSAGES } from "@/data/auth-copy";

/** Shows any failed call with the backend's safe message (never a blank page). */
export function ApiErrorNotice({ error }: { error: unknown }) {
  if (!error) return null;
  if (error instanceof ApiError) return <Notice tone="bad">{error.message}</Notice>;
  if (error instanceof NetworkError) return <Notice tone="bad">{AUTH_MESSAGES.unreachable}</Notice>;
  return <Notice tone="bad">{AUTH_MESSAGES.unreachable}</Notice>;
}
