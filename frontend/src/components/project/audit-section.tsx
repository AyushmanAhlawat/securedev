import { useCallback } from "react";
import { projectPageApi } from "@/api/project-page";
import { DataTable } from "@/components/ui/data-table";
import { ResourceView } from "@/components/ui/resource-view";
import { timeAgo } from "@/data/home-copy";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.audit;

/** The project's audit log (audit.view), newest first, as the server records it. */
export function AuditSection({ projectId }: { projectId: number }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.auditEvents(projectId, signal), [projectId]));
  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(events) => events.length === 0 ? <p className="text-sm text-muted">{copy.empty}</p> : (
        <DataTable caption={copy.body} rows={events} rowKey={(event) => event.auditEventId} columns={[
          { id: "when", header: copy.columns.when, cell: (event) => <span className="whitespace-nowrap">{timeAgo(event.occurredAt)}</span> },
          { id: "what", header: copy.columns.what, cell: (event) => event.auditEventType.toLowerCase().replaceAll("_", " ") },
          { id: "detail", header: copy.columns.detail, cell: (event) => <span className="font-mono text-xs [overflow-wrap:anywhere]">{event.auditTargetDescription}</span> },
        ]} />
      )}
    </ResourceView>
  );
}
