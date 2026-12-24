import { useCallback, useEffect, useState } from "react";
import { messagesApi, type UnreadCounts } from "@/api/messages";
import { appConfig } from "@/config";
import { startPolling } from "@/lib/github-popup";

const NONE: UnreadCounts = { all: 0, critical: 0, important: 0, info: 0 };

/** The inbox's unread counts per tab (one cheap call): asked now and every minute while the tab is visible. */
export function useUnreadMessages() {
  const [counts, setCounts] = useState<UnreadCounts>(NONE);
  const check = useCallback(async () => {
    try {
      setCounts(await messagesApi.unreadCounts());
    } catch {
      // keep the last counts; asked again on the next tick
    }
    return true;
  }, []);
  useEffect(() => startPolling(check, { intervalMs: appConfig.alertPollIntervalMs, immediate: true }), [check]);
  return { counts, setCounts, refresh: check };
}
