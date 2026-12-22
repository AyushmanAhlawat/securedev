import { ApiError, NetworkError } from "@/api/client";
import { Notice } from "@/components/ui/notice";
import { AUTH_MESSAGES } from "@/data/auth-copy";

/** Shows any failed call; an endpoint that does not exist yet (O2) is the "being upgraded" message, never a blank page. */
export function ApiErrorNotice({ error }: { error: unknown }) {
  if (!error) return null;
  if (error instanceof ApiError && error.isNotAvailable) {
    return <Notice tone="warn" title={AUTH_MESSAGES.upgradingTitle}>{AUTH_MESSAGES.upgrading}</Notice>;
  }
  if (error instanceof NetworkError) return <Notice tone="bad">{AUTH_MESSAGES.unreachable}</Notice>;
  if (error instanceof ApiError) return <Notice tone="bad">{error.message}</Notice>;
  return <Notice tone="bad">{AUTH_MESSAGES.unreachable}</Notice>;
}
