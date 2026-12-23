import { useCallback, useState } from "react";
import { Link } from "react-router-dom";
import { githubSettingsApi, type GithubSettings, type SettingsRepository } from "@/api/github-settings";
import { onboardingApi } from "@/api/onboarding";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { GithubConnectPanel } from "@/components/github/github-connect-panel";
import { SettingsLayout } from "@/components/layout/settings-layout";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { DataTable } from "@/components/ui/data-table";
import { EmptyState } from "@/components/ui/empty-state";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { SectionCard } from "@/components/ui/section-card";
import { appConfig } from "@/config";
import { timeAgo } from "@/data/home-copy";
import { GITHUB_SETTINGS_COPY as copy } from "@/data/settings-copy";
import { can, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

/** /settings/github (github.manage): connection, installations, repositories, Check again, Reconnect. */
export function SettingsGithubPage() {
  return (
    <SettingsLayout page="github" title={copy.title} subtitle={copy.subtitle} noAccess={copy.noAccess}>
      <GithubContent />
    </SettingsLayout>
  );
}

function GithubContent() {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => githubSettingsApi.get(signal), []));
  const [reposKey, setReposKey] = useState(0);
  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={copy.retry} onRetry={reload}>
      {(settings) => (
        <div className="space-y-5">
          <ConnectionCard settings={settings} onReconnected={() => { reload(); setReposKey((key) => key + 1); }} />
          {settings.connected && (
            <RepositoriesCard key={reposKey} onChecked={reload} />
          )}
        </div>
      )}
    </ResourceView>
  );
}

function ConnectionCard({ settings, onReconnected }: { settings: GithubSettings; onReconnected: () => void }) {
  const [reconnecting, setReconnecting] = useState(false);
  return (
    <SectionCard title={copy.status.title}
                 description={copy.status.projects(settings.projectCount, settings.disabledProjectCount)}
                 action={<Badge variant={settings.connected ? "soft" : "bad"}>
                   {settings.connected ? copy.status.connected : copy.status.notConnected}</Badge>}>
      <ul className="divide-y divide-line rounded-lg border border-line">
        {settings.installations.map((installation) => (
          <li key={installation.installationId} className="flex flex-wrap items-center gap-3 px-4 py-3">
            <span className="font-semibold">{installation.accountLogin}</span>
            <Badge variant={installation.status === "ACTIVE" ? "outline" : "bad"}>
              {copy.status.installationStatus[installation.status] ?? installation.status}
            </Badge>
            <span className="ml-auto text-xs text-muted">{copy.status.linkedBy(installation.linkedBy, timeAgo(installation.linkedAt))}</span>
          </li>
        ))}
      </ul>
      {settings.manageOnGithubUrl && (
        <div className="space-y-2">
          <Button asChild variant="outline">
            <a href={settings.manageOnGithubUrl} target="_blank" rel="noopener noreferrer">{copy.status.manageOnGithub}</a>
          </Button>
          <p className="text-sm text-muted">{copy.status.manageHint}</p>
        </div>
      )}
      {reconnecting ? (
        <div className="space-y-3 rounded-lg border border-line p-4">
          <GithubConnectPanel onChosen={() => { setReconnecting(false); onReconnected(); }} />
          <Button variant="ghost" onClick={() => setReconnecting(false)}>{copy.status.closeReconnect}</Button>
        </div>
      ) : (
        <Button variant={settings.connected ? "ghost" : "default"} onClick={() => setReconnecting(true)}>{copy.status.reconnect}</Button>
      )}
    </SectionCard>
  );
}

function RepositoriesCard({ onChecked }: { onChecked: () => void }) {
  const { me, refresh } = useSignedIn();
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => githubSettingsApi.repositories(signal), []));
  const check = useApiAction(githubSettingsApi.checkAgain);
  const add = useApiAction(onboardingApi.chooseRepositories);
  const [checked, setChecked] = useState<string | null>(null);
  const [adding, setAdding] = useState<string | null>(null);
  const mayAdd = can(me, PERMISSIONS.projectsCreate);

  async function checkAgain() {
    setChecked(null);
    const result = await check.run();
    if (result.ok) {
      setChecked(copy.repositories.checked(result.value.repositoryCount, result.value.disabledProjects, result.value.enabledProjects));
      reload();
      onChecked();
    }
  }

  async function addAsProject(repository: SettingsRepository) {
    const key = `${repository.owner}/${repository.name}`;
    setAdding(key);
    const result = await add.run([{ owner: repository.owner, name: repository.name }]);
    setAdding(null);
    if (result.ok) {
      reload();
      onChecked();
      void refresh();
    }
  }

  return (
    <SectionCard title={copy.repositories.title}
                 action={<Button variant="outline" size="sm" disabled={check.pending} onClick={checkAgain}>
                   {check.pending ? copy.repositories.checking : copy.repositories.checkAgain}</Button>}>
      {checked && <Notice tone="ok">{checked}</Notice>}
      <ApiErrorNotice error={check.error ?? add.error} />
      <ResourceView state={state} loadingLabel={copy.repositories.loading} retryLabel={copy.retry} onRetry={reload}>
        {(repositories) => repositories.length === 0 ? <EmptyState title={copy.repositories.empty} /> : (
          <DataTable caption={copy.repositories.title} rows={repositories} rowKey={(repository) => `${repository.installationId}/${repository.owner}/${repository.name}`}
                     columns={[
                       { id: "repository", header: copy.repositories.columns.repository, cell: (repository) => (
                         <span className="flex flex-wrap items-center gap-2">
                           <span className="font-mono [overflow-wrap:anywhere]">{repository.owner}/{repository.name}</span>
                           {repository.privateRepository && <Badge>{copy.repositories.private}</Badge>}
                         </span>) },
                       { id: "project", header: copy.repositories.columns.project, cell: (repository) => repository.projectId === null
                         ? <span className="text-muted">{copy.repositories.notAProject}</span>
                         : <Badge variant={repository.projectStatus === "ACTIVE" ? "soft" : "bad"}>
                             {copy.repositories.statuses[repository.projectStatus ?? ""] ?? repository.projectStatus}</Badge> },
                       { id: "actions", header: copy.repositories.columns.actions, className: "text-right", cell: (repository) =>
                         repository.projectId !== null
                           ? <Button asChild size="sm" variant="ghost"><Link to={`${appConfig.routes.project}/${repository.projectId}`}>{copy.repositories.open}</Link></Button>
                           : mayAdd && (
                             <Button size="sm" variant="outline" disabled={add.pending} onClick={() => addAsProject(repository)}>
                               {adding === `${repository.owner}/${repository.name}` ? copy.repositories.adding : copy.repositories.addAsProject}
                             </Button>) },
                     ]} />
        )}
      </ResourceView>
    </SectionCard>
  );
}
