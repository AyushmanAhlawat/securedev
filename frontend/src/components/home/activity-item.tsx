import type { ActivityItem as Activity } from "@/api/home";
import { HOME_COPY, timeAgo } from "@/data/home-copy";

const copy = HOME_COPY.activity;

/** One action: who (team view), what, which project, when. No file paths, no content. */
export function ActivityItem({ activity }: { activity: Activity }) {
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-1 px-5 py-3 text-sm">
      <span className="font-semibold">{activity.actorName ?? copy.you}</span>
      <span>{copy.types[activity.type] ?? activity.type.toLowerCase().replaceAll("_", " ")}</span>
      {activity.projectName && <span className="font-mono text-xs text-muted">{activity.projectName}</span>}
      <span className="ml-auto text-xs text-muted">{timeAgo(activity.occurredAt)}</span>
    </li>
  );
}
