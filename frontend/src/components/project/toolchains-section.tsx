import { type FormEvent, useCallback, useState } from "react";
import { projectPageApi, type Toolchains } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { FactList } from "@/components/ui/fact-list";
import { FormField } from "@/components/ui/form-field";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { Select } from "@/components/ui/select";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.toolchains;

/** Confirmed tool versions (and the repository's proposal); project.settings.manage picks from the approved versions. */
export function ToolchainsSection({ projectId, canEdit }: { projectId: number; canEdit: boolean }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.toolchains(projectId, signal), [projectId]));
  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(toolchains) => (
        <div className="space-y-4">
          {toolchains.confirmed.length === 0 ? <p className="text-sm text-muted">{copy.empty}</p> : (
            <FactList facts={toolchains.confirmed.map((toolchain) => ({ label: toolchain.tool, value: (
              <span className="flex flex-wrap items-center gap-2">
                <span className="font-mono">{toolchain.exactVersion ?? toolchain.requestedVersion}</span>
                <Badge variant={toolchain.installState === "READY" ? "soft" : "outline"}>
                  {toolchain.installState === "READY" ? copy.ready : copy.notReady}</Badge>
              </span>) }))} />
          )}
          {toolchains.proposed.length > 0 && (
            <Notice title={copy.proposed}>
              {toolchains.proposed.map((toolchain) => `${toolchain.tool} ${toolchain.requestedVersion}`).join(", ")}
            </Notice>
          )}
          {canEdit && <ToolchainsForm projectId={projectId} toolchains={toolchains} onSaved={reload} />}
        </div>
      )}
    </ResourceView>
  );
}

function ToolchainsForm({ projectId, toolchains, onSaved }: { projectId: number; toolchains: Toolchains; onSaved: () => void }) {
  const initial = Object.fromEntries(Object.keys(toolchains.approvedVersions).map((tool) => [tool,
    toolchains.confirmed.find((item) => item.tool === tool)?.requestedVersion ?? ""]));
  const [versions, setVersions] = useState<Record<string, string>>(initial);
  const [tauri, setTauri] = useState(toolchains.tauriImageEnabled);
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(projectPageApi.saveToolchains);
  const proposedOnes = toolchains.proposed.filter((item) => toolchains.approvedVersions[item.tool]?.includes(item.requestedVersion));

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    const chosen = Object.entries(versions).filter(([, version]) => version).map(([tool, version]) => ({ tool, version }));
    if ((await run(projectId, chosen, tauri)).ok) {
      setSaved(true);
      onSaved();
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4 border-t border-line pt-4" noValidate>
      <div className="grid gap-4 sm:grid-cols-2">
        {Object.entries(toolchains.approvedVersions).map(([tool, options]) => (
          <FormField key={tool} id={`toolchain-${tool}`} label={tool}>
            <Select id={`toolchain-${tool}`} value={versions[tool] ?? ""}
                    options={[{ value: "", label: copy.none }, ...options.map((version) => ({ value: version, label: version }))]}
                    onChange={(e) => setVersions({ ...versions, [tool]: e.target.value })} />
          </FormField>
        ))}
      </div>
      <label className="flex items-center gap-2 text-sm">
        <input type="checkbox" checked={tauri} onChange={(e) => setTauri(e.target.checked)} /> {copy.tauri}
      </label>
      <ApiErrorNotice error={error} />
      {saved && <Notice tone="ok">{copy.saved}</Notice>}
      <div className="flex flex-wrap gap-3">
        <Button type="submit" disabled={pending}>{pending ? copy.saving : copy.save}</Button>
        {proposedOnes.length > 0 && (
          <Button type="button" variant="outline" onClick={() => setVersions({ ...versions,
            ...Object.fromEntries(proposedOnes.map((item) => [item.tool, item.requestedVersion])) })}>{copy.useProposed}</Button>
        )}
      </div>
    </form>
  );
}
