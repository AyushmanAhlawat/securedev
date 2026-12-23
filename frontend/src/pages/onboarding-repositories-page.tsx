import { useCallback, useState } from "react";
import { onboardingApi, type InstallationRepository } from "@/api/onboarding";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { OnboardingLayout } from "@/components/layout/onboarding-layout";
import { SelectableList } from "@/components/onboarding/selectable-list";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { ResourceView } from "@/components/ui/resource-view";
import { ONBOARDING_COPY, ONBOARDING_STEPS } from "@/data/onboarding-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";
import { useSignedIn } from "@/lib/signed-in-context";

const copy = ONBOARDING_COPY.repositories;
const keyOf = (repository: InstallationRepository) => `${repository.owner}/${repository.name}`;

/** Step 2 (owners): the repositories the company's installation can see; the chosen ones become projects. */
export function OnboardingRepositoriesPage() {
  const { refresh } = useSignedIn();
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => onboardingApi.repositories(signal), []));
  const [selected, setSelected] = useState<ReadonlySet<string>>(new Set());
  const create = useApiAction(onboardingApi.chooseRepositories);
  const reconnect = useApiAction(onboardingApi.connectStatus);

  function toggle(id: string) {
    setSelected((current) => {
      const next = new Set(current);
      if (next.has(id)) next.delete(id); else next.add(id);
      return next;
    });
  }

  async function createProjects(repositories: InstallationRepository[]) {
    const chosen = repositories.filter((repository) => selected.has(keyOf(repository)))
      .map(({ owner, name }) => ({ owner, name }));
    const result = await create.run(chosen);
    if (result.ok) await refresh(); // the gate then opens the next step
  }

  /** GitHub's page for the App in a new tab; this page stays, and "Check again" reloads the list. */
  async function changeAccess() {
    const result = await reconnect.run();
    if (result.ok) window.open(result.value.installUrl, "_blank", "noopener");
  }

  return (
    <OnboardingLayout title={copy.title} subtitle={copy.subtitle} steps={ONBOARDING_STEPS} current="repositories">
      <ResourceView state={state} loadingLabel={copy.loading} retryLabel={ONBOARDING_COPY.retry} onRetry={reload}>
        {(repositories) => repositories.length === 0
          ? (
            <div className="rounded-xl border border-line bg-panel">
              <EmptyState title={copy.emptyTitle} body={copy.emptyBody}
                          action={
                            <div className="flex flex-wrap justify-center gap-3">
                              <Button variant="outline" onClick={changeAccess} disabled={reconnect.pending}>{copy.emptyAction}</Button>
                              <Button variant="ghost" onClick={reload}>{copy.checkAgain}</Button>
                            </div>
                          } />
              {reconnect.error !== null && <div className="p-5 pt-0"><ApiErrorNotice error={reconnect.error} /></div>}
            </div>
          )
          : (
            <>
              <SelectableList
                label={copy.listLabel}
                selected={selected}
                onToggle={toggle}
                items={repositories.map((repository) => ({
                  id: keyOf(repository),
                  title: keyOf(repository),
                  detail: repository.defaultBranch ? `${copy.defaultBranch}: ${repository.defaultBranch}` : undefined,
                  disabled: repository.connected,
                  tags: (
                    <>
                      {repository.privateRepository && <Badge>{copy.privateLabel}</Badge>}
                      {repository.connected && <Badge variant="soft">{copy.alreadyConnected}</Badge>}
                    </>
                  ),
                }))}
              />
              {create.error !== null && <div className="mt-6"><ApiErrorNotice error={create.error} /></div>}
              <Button className="mt-8" onClick={() => createProjects(repositories)}
                      disabled={selected.size === 0 || create.pending}>
                {create.pending ? copy.pending : copy.action(selected.size)}
              </Button>
            </>
          )}
      </ResourceView>
    </OnboardingLayout>
  );
}
