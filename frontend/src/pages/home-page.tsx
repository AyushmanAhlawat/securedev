import { useCallback, useState } from "react";
import { Link } from "react-router-dom";
import { projectsApi, type Project } from "@/api/projects";
import { AppLayout } from "@/components/layout/app-layout";
import { InviteTeamCard } from "@/components/team/invite-team-card";
import { ProjectAccessDialog } from "@/components/team/project-access-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { ResourceView } from "@/components/ui/resource-view";
import { appConfig } from "@/config";
import { HOME_COPY } from "@/data/home-copy";
import { PROJECT_ACCESS_COPY } from "@/data/team-copy";
import { can, canAny, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiResource } from "@/lib/use-api-resource";

/** Home, from real data only (Step B adds resume, what's new and activity). */
export function HomePage() {
  const { me } = useSignedIn();
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectsApi.list(signal), []));
  const [managing, setManaging] = useState<Project | null>(null);
  // The server decides per project; the button shows where the answer can be yes.
  const mayManageAccess = (project: Project) => project.myProjectMemberRole === "OWNER"
    || canAny(me, [PERMISSIONS.projectMembersManage, PERMISSIONS.projectsManage]);

  return (
    <AppLayout>
      <h1 className="sr-only">{HOME_COPY.title}</h1>
      {can(me, PERMISSIONS.membersInvite) && <InviteTeamCard />}
      <Card className="overflow-hidden">
        <CardHeader>
          <CardTitle>{HOME_COPY.projectsTitle}</CardTitle>
          {state.kind === "ready" && <span className="text-xs text-muted">{HOME_COPY.projectsCount(state.data.length)}</span>}
        </CardHeader>
        <ResourceView state={state} loadingLabel={HOME_COPY.projectsLoading} retryLabel={HOME_COPY.retry} onRetry={reload}>
          {(projects) => projects.length === 0
            ? <EmptyState title={HOME_COPY.projectsEmptyTitle} body={HOME_COPY.projectsEmptyBody} />
            : (
              <ul className="divide-y divide-line">
                {projects.map((project) => (
                  <li key={project.sharedProjectId} className="flex flex-wrap items-center gap-3 pr-5 hover:bg-selected/60">
                    <Link to={`${appConfig.routes.workspace}/${project.sharedProjectId}`}
                          className="flex min-w-0 flex-[1_1_320px] flex-wrap items-center gap-x-4 gap-y-1 px-5 py-3.5">
                      <span className="min-w-0 flex-[1_1_240px] font-semibold [overflow-wrap:anywhere]">{project.githubRepoFullName}</span>
                      <Badge>{HOME_COPY.roles[project.myProjectMemberRole] ?? project.myProjectMemberRole}</Badge>
                      <span className="font-mono text-xs text-muted">{project.mySharedFolderPath ?? HOME_COPY.wholeProject}</span>
                      {project.sharedProjectStatus !== "ACTIVE" && <Badge variant="bad">{HOME_COPY.inactive}</Badge>}
                    </Link>
                    {mayManageAccess(project) && (
                      <Button size="sm" variant="outline" onClick={() => setManaging(project)}>{PROJECT_ACCESS_COPY.action}</Button>
                    )}
                  </li>
                ))}
              </ul>
            )}
        </ResourceView>
      </Card>
      <ProjectAccessDialog project={managing} onClose={() => setManaging(null)} canInvite={can(me, PERMISSIONS.membersInvite)} />
    </AppLayout>
  );
}
