import { Link } from "react-router-dom";
import type { Alert } from "@/api/alerts";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ALERTS_COPY, timeAgo } from "@/data/home-copy";
import { cn } from "@/lib/utils";

const SEVERITY_VARIANT = { INFO: "outline", WARNING: "soft", CRITICAL: "bad" } as const;

/** One alert: severity, title, when, unread dot; opens its page; "Mark read" when unread. */
export function AlertItem({ alert, onMarkRead, compact = false }: {
  alert: Alert;
  onMarkRead?: (alert: Alert) => void;
  compact?: boolean;
}) {
  return (
    <li className={cn("flex gap-3 px-5 py-3", compact && "px-4 py-2.5")}>
      <span aria-hidden="true" className={cn("mt-2 size-2 shrink-0 rounded-full", alert.read ? "bg-transparent" : "bg-action")} />
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
          <Badge variant={SEVERITY_VARIANT[alert.severity]}>{ALERTS_COPY.severities[alert.severity] ?? alert.severity}</Badge>
          <span>{timeAgo(alert.createdAt)}</span>
          {!alert.read && <span className="sr-only">Unread</span>}
        </div>
        <p className="mt-1 font-semibold leading-snug [overflow-wrap:anywhere]">
          {alert.link ? <Link to={alert.link} className="hover:underline">{alert.title}</Link> : alert.title}
        </p>
        {alert.body && !compact && <p className="mt-0.5 text-sm text-muted">{alert.body}</p>}
      </div>
      {!alert.read && onMarkRead && (
        <Button size="sm" variant="ghost" className="shrink-0 self-start" onClick={() => onMarkRead(alert)}>
          {ALERTS_COPY.markRead}
        </Button>
      )}
    </li>
  );
}
