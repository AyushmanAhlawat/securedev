import { Link } from "react-router-dom";
import type { UpdateItem as Update } from "@/api/home";
import { Badge } from "@/components/ui/badge";
import { appConfig } from "@/config";
import { HOME_COPY, timeAgo } from "@/data/home-copy";
import { cn } from "@/lib/utils";

const copy = HOME_COPY.updates;

/** One update: a default-branch change (counts only, never file names). Announcements are channel messages (M). */
export function UpdateItem({ update, projectName }: { update: Update; projectName: string }) {
  const counts = copy.changedFiles(update.changedFilesInYourFolder, update.totalChangedFiles);
  return (
    <li className="flex gap-3 px-5 py-3">
      <span aria-hidden="true" className={cn("mt-2 size-2 shrink-0 rounded-full", update.read ? "bg-transparent" : "bg-action")} />
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
          <Badge variant="soft">{copy.defaultBranch}</Badge>
          <Link to={`${appConfig.routes.project}/${update.sharedProjectId}`} className="hover:underline">{projectName}</Link>
          <span>· {timeAgo(update.createdAt)}</span>
          {!update.read && <span className="sr-only">Unread</span>}
        </div>
        <p className="mt-1 font-semibold leading-snug [overflow-wrap:anywhere]">{update.title}</p>
        {counts && <p className="mt-0.5 text-xs text-muted">{counts}</p>}
      </div>
    </li>
  );
}
