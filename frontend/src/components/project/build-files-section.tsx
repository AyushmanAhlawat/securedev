import { type FormEvent, useCallback, useState } from "react";
import { projectPageApi, type BuildFiles } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Textarea } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.buildFiles;

/** Root build files folder members may read; project.settings.manage edits the list. */
export function BuildFilesSection({ projectId, canEdit }: { projectId: number; canEdit: boolean }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.buildFiles(projectId, signal), [projectId]));
  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(buildFiles) => canEdit ? <BuildFilesForm projectId={projectId} buildFiles={buildFiles} />
        : buildFiles.fileNames.length === 0 ? <p className="text-sm text-muted">{copy.empty}</p>
          : <ul className="flex flex-wrap gap-2">{buildFiles.fileNames.map((name) => (
              <li key={name} className="rounded-md border border-line px-2 py-1 font-mono text-xs">{name}</li>))}</ul>}
    </ResourceView>
  );
}

function BuildFilesForm({ projectId, buildFiles }: { projectId: number; buildFiles: BuildFiles }) {
  const [text, setText] = useState(buildFiles.fileNames.join("\n"));
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(projectPageApi.saveBuildFiles);
  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    const names = text.split("\n").map((line) => line.trim()).filter(Boolean);
    if ((await run(projectId, names)).ok) setSaved(true);
  }
  return (
    <form onSubmit={submit} className="space-y-4" noValidate>
      <FormField id="buildFiles" label={copy.label}>
        <Textarea id="buildFiles" rows={5} className="font-mono" value={text} onChange={(e) => setText(e.target.value)} />
      </FormField>
      <ApiErrorNotice error={error} />
      {saved && <Notice tone="ok">{copy.saved}</Notice>}
      <Button type="submit" disabled={pending}>{pending ? copy.saving : copy.save}</Button>
    </form>
  );
}
