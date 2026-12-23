import { useCallback, useState } from "react";
import { projectPageApi, type ServicesDefinition } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { ServicesDefinitionView } from "@/components/project/services-definition";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.services;

/** The confirmed services and, for project.services.confirm, the proposal to confirm; the status in my workspace. */
export function ServicesSection({ projectId, canConfirm, workspaceId }: { projectId: number; canConfirm: boolean; workspaceId: string | null }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.services(projectId, signal), [projectId]));
  const action = useApiAction(async (work: () => Promise<unknown>) => work());
  const [done, setDone] = useState<string | null>(null);

  async function run(work: () => Promise<unknown>, message: string) {
    setDone(null);
    if ((await action.run(work)).ok) {
      setDone(message);
      reload();
    }
  }

  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(services) => (
        <div className="space-y-5">
          {done && <Notice tone="ok">{done}</Notice>}
          <ApiErrorNotice error={action.error} />
          <div className="space-y-3">
            <h3 className="text-sm font-semibold">{copy.confirmed(services.confirmed?.version)}</h3>
            {services.confirmed ? <ServicesDefinitionView definition={services.confirmed} /> : <p className="text-sm text-muted">{copy.none}</p>}
          </div>
          {canConfirm && services.proposed && (
            <div className="space-y-3 rounded-lg border border-line p-4">
              <h3 className="text-sm font-semibold">{copy.proposed}</h3>
              <ServicesDefinitionView definition={services.proposed} />
              {services.proposed.problems && services.proposed.problems.length > 0 && (
                <Notice tone="warn" title={copy.problems}><ul className="list-disc pl-5">{services.proposed.problems.map((problem) => <li key={problem}>{problem}</li>)}</ul></Notice>
              )}
              <Button disabled={action.pending || Boolean(services.proposed.problems?.length)}
                      onClick={() => run(() => projectPageApi.confirmServices(projectId, definitionOf(services.proposed!)), copy.confirmed_)}>
                {action.pending ? copy.confirming : copy.confirm}
              </Button>
            </div>
          )}
          {canConfirm && (
            <Button variant="outline" disabled={action.pending}
                    onClick={() => run(() => projectPageApi.importCompose(projectId), copy.imported)}>
              {copy.importCompose}
            </Button>
          )}
          {workspaceId && <WorkspaceServicesStatus workspaceId={workspaceId} />}
        </div>
      )}
    </ResourceView>
  );
}

/** What PUT /services takes: the proposal as the server sent it to a confirmer (with env values). */
function definitionOf(proposal: ServicesDefinition) {
  return {
    services: proposal.services.map(({ image, alias, port, env, init }) => ({ image, alias, port, env, init })),
    env: proposal.env, setup: proposal.setup, run: proposal.run,
  };
}

function WorkspaceServicesStatus({ workspaceId }: { workspaceId: string }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.servicesStatus(workspaceId, signal), [workspaceId]));
  return (
    <div className="space-y-2">
      <h3 className="text-sm font-semibold">{copy.status}</h3>
      <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
        {(status) => !status.services?.length ? <p className="text-sm text-muted">{copy.noStatus}</p> : (
          <ul className="flex flex-wrap gap-2">{status.services.map((service) => (
            <li key={service.alias}><Badge variant={service.state === "RUNNING" ? "soft" : "outline"}>{service.alias}: {service.state.toLowerCase()}</Badge></li>))}
          </ul>
        )}
      </ResourceView>
    </div>
  );
}
