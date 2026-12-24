import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { Bell } from "lucide-react";
import { messagesApi, type InboxItem } from "@/api/messages";
import { MessageRow } from "@/components/messages/message-row";
import { Button } from "@/components/ui/button";
import { LoadingState } from "@/components/ui/loading-state";
import { appConfig } from "@/config";
import { ALERTS_COPY, HOME_COPY } from "@/data/home-copy";
import { MESSAGES_COPY } from "@/data/messages-copy";
import { useUnreadMessages } from "@/lib/use-unread-messages";

const LATEST = 5;

/** Header bell: the inbox's unread count (polled every minute while visible) and its latest items; opens the inbox. */
export function AlertsBell() {
  const { counts, setCounts } = useUnreadMessages();
  const [open, setOpen] = useState(false);
  const [latest, setLatest] = useState<InboxItem[] | null>(null);
  const wrap = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const controller = new AbortController();
    messagesApi.inbox("ALL", null, LATEST, controller.signal).then((page) => setLatest(page.items))
      .catch(() => { if (!controller.signal.aborted) setLatest([]); });
    const onDown = (event: PointerEvent) => { if (!wrap.current?.contains(event.target as Node)) setOpen(false); };
    const onKey = (event: KeyboardEvent) => { if (event.key === "Escape") setOpen(false); };
    document.addEventListener("pointerdown", onDown);
    document.addEventListener("keydown", onKey);
    return () => {
      controller.abort();
      document.removeEventListener("pointerdown", onDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  async function markRead(item: InboxItem) {
    setCounts(await messagesApi.markRead(item.itemId));
    setLatest((current) => current?.map((row) => (row.itemId === item.itemId ? { ...row, read: true } : row)) ?? null);
  }

  return (
    <div ref={wrap} className="relative">
      <button type="button" aria-label={ALERTS_COPY.bell(counts.all)} aria-haspopup="dialog" aria-expanded={open}
              onClick={() => { setLatest(null); setOpen((current) => !current); }}
              className="relative grid size-10 place-items-center rounded-lg border border-line text-ink hover:bg-selected">
        <Bell className="size-[18px]" aria-hidden="true" />
        {counts.all > 0 && (
          <span aria-hidden="true" className="absolute -right-1.5 -top-1.5 grid h-[18px] min-w-[18px] place-items-center rounded-full bg-action px-1 text-[11px] font-bold text-on-action">
            {counts.all > 99 ? "99+" : counts.all}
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
              : <ul className="max-h-96 divide-y divide-line overflow-y-auto">{latest.map((item) => (
                  <MessageRow key={item.itemId} level={item.level} title={item.title} body={null} sender={item.sender}
                              createdAt={item.createdAt} read={item.read} link={item.link} copyLineLimit={item.copyLineLimit}
                              watermark={item.watermark} onCopyBlocked={() => undefined}
                              actions={!item.read && <Button size="sm" variant="ghost" onClick={() => markRead(item)}>{MESSAGES_COPY.markRead}</Button>} />))}
                </ul>}
          <Link to={appConfig.routes.inbox} onClick={() => setOpen(false)}
                className="block border-t border-line px-4 py-2.5 text-center text-sm font-semibold text-action hover:bg-selected">
            {HOME_COPY.alerts.seeAll}
          </Link>
        </div>
      )}
    </div>
  );
}
