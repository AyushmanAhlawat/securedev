import { Link } from "react-router-dom";
import type { Home } from "@/api/home";
import { Button } from "@/components/ui/button";
import { appConfig } from "@/config";
import { HOME_COPY, timeAgo } from "@/data/home-copy";

const copy = HOME_COPY.resume;

/** The most recently used workspace (hidden when there is none). */
export function ResumeCard({ resume }: { resume: NonNullable<Home["resume"]> }) {
  return (
    <section aria-label={copy.eyebrow} className="flex flex-wrap items-center gap-4 rounded-xl border border-action bg-action/5 p-5">
      <div className="min-w-0 flex-[1_1_320px]">
        <p className="text-xs font-semibold uppercase tracking-wider text-action">{copy.eyebrow}</p>
        <p className="mt-1.5 text-xl font-bold [overflow-wrap:anywhere]">{resume.projectName}</p>
        <p className="mt-1 text-sm text-muted">
          {HOME_COPY.projects.workspace[resume.workspaceStatus] ?? resume.workspaceStatus} · {copy.lastActive(timeAgo(resume.lastActiveAt))}
        </p>
      </div>
      <Button asChild><Link to={`${appConfig.routes.workspace}/${resume.projectId}`}>{copy.open}</Link></Button>
    </section>
  );
}
