import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { Bell } from "lucide-react";
import { alertsApi, type Alert } from "@/api/alerts";
import { AlertItem } from "@/components/home/alert-item";
import { LoadingState } from "@/components/ui/loading-state";
import { appConfig } from "@/config";
import { ALERTS_COPY, HOME_COPY } from "@/data/home-copy";
import { useUnreadAlerts } from "@/lib/use-unread-alerts";

/** Header bell: unread count (polled every minute while visible) and the latest alerts; "See all" opens /alerts. */
export function AlertsBell() {
  const { unread, setUnread } = useUnreadAlerts();
  const [open, setOpen] = useState(false);
  const [latest, setLatest] = useState<Alert[] | null>(null);
  const wrap = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    let current = true;
    alertsApi.list({ limit: 5 }).then((page) => { if (current) setLatest(page.items); }).catch(() => { if (current) setLatest([]); });
    const onDown = (event: PointerEvent) => { if (!wrap.current?.contains(event.target as Node)) setOpen(false); };
    const onKey = (event: KeyboardEvent) => { if (event.key === "Escape") setOpen(false); };
    document.addEventListener("pointerdown", onDown);
    document.addEventListener("keydown", onKey);
    return () => {
      current = false;
      document.removeEventListener("pointerdown", onDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  async function markRead(alert: Alert) {
    const { unreadCount } = await alertsApi.markRead(alert.alertId);
    setUnread(unreadCount);
    setLatest((current) => current?.map((item) => (item.alertId === alert.alertId ? { ...item, read: true } : item)) ?? null);
  }

  return (
    <div ref={wrap} className="relative">
      <button type="button" aria-label={ALERTS_COPY.bell(unread)} aria-haspopup="dialog" aria-expanded={open}
              onClick={() => { setLatest(null); setOpen((current) => !current); }}
              className="relative grid size-10 place-items-center rounded-lg border border-line text-ink hover:bg-selected">
        <Bell className="size-[18px]" aria-hidden="true" />
        {unread > 0 && (
          <span aria-hidden="true" className="absolute -right-1.5 -top-1.5 grid h-[18px] min-w-[18px] place-items-center rounded-full bg-action px-1 text-[11px] font-bold text-on-action">
            {unread > 99 ? "99+" : unread}
          </span>
        )}
      </button>
      {open && (
        <div role="dialog" aria-label={ALERTS_COPY.bellTitle}
             className="absolute right-0 z-50 mt-2 w-[min(24rem,calc(100vw-2rem))] rounded-xl border border-line bg-panel shadow-2xl shadow-black/30">
          {latest === null
            ? <LoadingState label={ALERTS_COPY.loading} />
            : latest.length === 0
              ? <p className="px-4 py-6 text-center text-sm text-muted">{HOME_COPY.alerts.empty}</p>
              : <ul className="divide-y divide-line">{latest.map((alert) => <AlertItem key={alert.alertId} alert={alert} compact onMarkRead={markRead} />)}</ul>}
          <Link to={appConfig.routes.alerts} onClick={() => setOpen(false)}
                className="block border-t border-line px-4 py-2.5 text-center text-sm font-semibold text-action hover:bg-selected">
            {HOME_COPY.alerts.seeAll}
          </Link>
        </div>
      )}
    </div>
  );
}
