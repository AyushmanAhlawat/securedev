import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import type { MessageLevel, Sender } from "@/api/messages";
import { MessageBody } from "@/components/messages/message-body";
import { Badge } from "@/components/ui/badge";
import { timeAgo } from "@/data/home-copy";
import { MESSAGES_COPY as copy } from "@/data/messages-copy";
import { cn } from "@/lib/utils";

const LEVEL_VARIANT = { INFO: "outline", IMPORTANT: "soft", CRITICAL: "bad" } as const;

/**
 * One inbox item, sent message or channel message: level, who, when, unread dot, the title (a link when it has a
 * page), the guarded text and the actions the caller allows (mark read, reply, mute).
 */
export function MessageRow({ level, title, body, sender, createdAt, read = true, link, audience, copyLineLimit, watermark,
  onCopyBlocked, actions }: {
  level: MessageLevel;
  title: string;
  body: string | null;
  sender: Sender | null;
  createdAt: string;
  read?: boolean;
  link?: string | null;
  audience?: string | null;
  copyLineLimit: number | null;
  watermark: boolean | null;
  onCopyBlocked: (limit: number) => void;
  actions?: ReactNode;
}) {
  const who = sender === null ? copy.system : sender.name ?? copy.formerMember;
  return (
    <li className="flex min-w-0 gap-3 px-5 py-3">
      <span aria-hidden="true" className={cn("mt-2 size-2 shrink-0 rounded-full", read ? "bg-transparent" : "bg-action")} />
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
          <Badge variant={LEVEL_VARIANT[level]}>{copy.levels[level] ?? level}</Badge>
          <span className="font-semibold text-ink">{who}</span>
          {audience && <span>{copy.to(copy.audiences[audience] ?? audience)}</span>}
          <span>· {timeAgo(createdAt)}</span>
          {!read && <span className="sr-only">Unread</span>}
        </div>
        <p className="mt-1 font-semibold leading-snug [overflow-wrap:anywhere]">
          {link ? <Link to={link} className="hover:underline">{title}</Link> : title}
        </p>
        {body && <MessageBody text={body} copyLineLimit={copyLineLimit} watermark={watermark} onCopyBlocked={onCopyBlocked} />}
        {actions && <div className="mt-2 flex flex-wrap gap-2">{actions}</div>}
      </div>
    </li>
  );
}
