import { Link } from "react-router-dom";
import type { HomeProject } from "@/api/home";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { appConfig } from "@/config";
import { HOME_COPY } from "@/data/home-copy";

const copy = HOME_COPY.projects;

/**
 * One project on Home: role/access, workspace state, commits behind, my last test result, unread updates, and Manage
 * access if allowed.
 */
export function ProjectRow({ project, onManageAccess }: { project: HomeProject; onManageAccess: (project: HomeProject) => void }) {
  return (
    <li className="flex flex-wrap items-center gap-3 pr-5 hover:bg-selected/60">
      <Link to={`${appConfig.routes.project}/${project.projectId}`}
            className="flex min-w-0 flex-[1_1_320px] flex-wrap items-center gap-x-3 gap-y-1.5 px-5 py-3.5">
        <span className="min-w-40 flex-[1_1_14rem] font-semibold [overflow-wrap:anywhere]">{project.name}</span>
        <span className="flex flex-wrap gap-1.5">
          {project.member
            ? <Badge>{copy.roles[project.myRole ?? ""] ?? project.myRole}</Badge>
            : <Badge variant="outline">{copy.notMember}</Badge>}
          {project.member && <Badge variant="outline">{project.folder ?? copy.wholeProject}</Badge>}
          {project.readOnly && <Badge variant="outline">{copy.readOnly}</Badge>}
          {project.status !== "ACTIVE" && <Badge variant="bad">{copy.inactive}</Badge>}
          {project.unreadUpdates > 0 && <Badge variant="action">{copy.unread(project.unreadUpdates)}</Badge>}
        </span>
        <span className="text-xs text-muted">
          {copy.workspace[project.workspaceStatus] ?? project.workspaceStatus}
          {project.commitsBehind !== null && ` · ${project.commitsBehind === 0 ? copy.upToDate : copy.behind(project.commitsBehind)}`}
          {project.lastTestStatus && ` · ${copy.tests[project.lastTestStatus] ?? project.lastTestStatus}`}
          {project.memberCount !== null && ` · ${copy.members(project.memberCount)}`}
        </span>
      </Link>
      {project.canManageAccess && (
        <Button size="sm" variant="outline" className="shrink-0" onClick={() => onManageAccess(project)}>{copy.manageAccess}</Button>
      )}
    </li>
  );
}
