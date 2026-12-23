import { useCallback, useEffect, useState } from "react";
import { alertsApi } from "@/api/alerts";
import { appConfig } from "@/config";
import { startPolling } from "@/lib/github-popup";

/** The bell's unread count: asked now and every minute while the tab is visible (paused when hidden). */
export function useUnreadAlerts() {
  const [unread, setUnread] = useState(0);
  const check = useCallback(async () => {
    try {
      setUnread((await alertsApi.unreadCount()).unreadCount);
    } catch {
      // keep the last count; asked again on the next tick
    }
    return true;
  }, []);
  useEffect(() => startPolling(check, { intervalMs: appConfig.alertPollIntervalMs, immediate: true }), [check]);
  return { unread, setUnread, refresh: check };
}
