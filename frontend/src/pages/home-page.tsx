import { useCallback } from "react";
import { Link } from "react-router-dom";
import { projectsApi } from "@/api/projects";
import { AppLayout } from "@/components/layout/app-layout";
import { Badge } from "@/components/ui/badge";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { ResourceView } from "@/components/ui/resource-view";
import { appConfig } from "@/config";
import { HOME_COPY } from "@/data/home-copy";
import { useApiResource } from "@/lib/use-api-resource";

/** Home, from real data only (Step B adds resume, what's new and activity). */
export function HomePage() {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectsApi.list(signal), []));
  return (
    <AppLayout>
      <h1 className="sr-only">{HOME_COPY.title}</h1>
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
                  <li key={project.sharedProjectId}>
                    <Link to={`${appConfig.routes.workspace}/${project.sharedProjectId}`}
                          className="flex flex-wrap items-center gap-x-4 gap-y-1 px-5 py-3.5 hover:bg-selected/60">
                      <span className="min-w-0 flex-[1_1_240px] font-semibold">{project.githubRepoFullName}</span>
                      <Badge>{HOME_COPY.roles[project.myProjectMemberRole] ?? project.myProjectMemberRole}</Badge>
                      <span className="font-mono text-xs text-muted">{project.mySharedFolderPath ?? HOME_COPY.wholeProject}</span>
                      {project.sharedProjectStatus !== "ACTIVE" && <Badge variant="bad">{HOME_COPY.inactive}</Badge>}
                    </Link>
                  </li>
                ))}
              </ul>
            )}
        </ResourceView>
      </Card>
    </AppLayout>
  );
}
