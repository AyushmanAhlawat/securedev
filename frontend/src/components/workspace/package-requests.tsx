import { useCallback } from "react";
import { workspaceApi } from "@/api/workspace";
import { DataTable } from "@/components/ui/data-table";
import { ResourceView } from "@/components/ui/resource-view";
import { timeAgo } from "@/data/home-copy";
import { WORKSPACE_COPY } from "@/data/workspace-copy";
import { useApiResource } from "@/lib/use-api-resource";

const copy = WORKSPACE_COPY.packages;

/** Packages this workspace downloaded through the package gateway (audit.view; the server sends the project's log). */
export function PackageRequests({ projectId, workspaceId, retryLabel }: { projectId: number; workspaceId: string; retryLabel: string }) {
  const { state, reload } = useApiResource(useCallback(async (signal: AbortSignal) =>
    (await workspaceApi.packageRequests(projectId, signal)).filter((request) => request.workspaceId === workspaceId),
  [projectId, workspaceId]));
  return (
    <div className="p-3">
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={retryLabel} onRetry={reload}>
        {(requests) => requests.length === 0 ? <p className="text-sm text-muted">{copy.none}</p> : (
          <DataTable caption={copy.columns.name} rows={requests} rowKey={(request) => `${request.ecosystem}/${request.packageName}@${request.packageVersion}`}
                     columns={[
                       { id: "name", header: copy.columns.name, cell: (request) => <span className="font-mono">{request.packageName}</span> },
                       { id: "version", header: copy.columns.version, cell: (request) => <span className="font-mono text-xs">{request.packageVersion}</span> },
                       { id: "ecosystem", header: copy.columns.ecosystem, cell: (request) => request.ecosystem.toLowerCase() },
                       { id: "count", header: copy.columns.count, cell: (request) => request.requestCount },
                       { id: "last", header: copy.columns.last, cell: (request) => timeAgo(request.lastSeenAt) },
                     ]} />
        )}
      </ResourceView>
    </div>
  );
}
