import { useCallback } from "react";
import { projectPageApi } from "@/api/project-page";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable } from "@/components/ui/data-table";
import { ResourceView } from "@/components/ui/resource-view";
import { useApiResource } from "@/lib/use-api-resource";

type Copy = {
  loading: string;
  none: string;
  refresh: string;
  retry: string;
  columns: { name: string; image: string; port: string; state: string; reason: string };
  states: Record<string, string>;
};

/** The project services of this workspace (databases and the like): running or failed, and why. */
export function ServicesStatus({ workspaceId, copy }: { workspaceId: string; copy: Copy }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.servicesStatus(workspaceId, signal), [workspaceId]));
  return (
    <div className="space-y-3 p-3">
      <Button size="sm" variant="outline" onClick={reload}>{copy.refresh}</Button>
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
        {(status) => !status.services?.length ? <p className="text-sm text-muted">{copy.none}</p> : (
          <DataTable caption={copy.columns.name} rows={status.services} rowKey={(service) => service.alias} columns={[
            { id: "name", header: copy.columns.name, cell: (service) => <span className="font-mono">{service.alias}</span> },
            { id: "image", header: copy.columns.image, cell: (service) => <span className="font-mono text-xs">{service.image}</span> },
            { id: "port", header: copy.columns.port, cell: (service) => service.port },
            { id: "state", header: copy.columns.state, cell: (service) => (
              <Badge variant={service.state === "RUNNING" ? "soft" : service.state === "FAILED" ? "bad" : "outline"}>
                {copy.states[service.state] ?? service.state.toLowerCase()}</Badge>) },
            { id: "reason", header: copy.columns.reason, cell: (service) => <span className="text-xs text-muted">{service.reason}</span> },
          ]} />
        )}
      </ResourceView>
    </div>
  );
}
