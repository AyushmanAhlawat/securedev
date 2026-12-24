import { type FormEvent, useCallback, useState } from "react";
import { projectPageApi, type ProjectTests, type TestDefinitionView } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input, Textarea } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { Select } from "@/components/ui/select";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.tests;

/**
 * Feature T: the project's test commands (proposed from the repository, confirmed with project.settings.manage) and
 * its test gate. Members read them; what is editable comes from the server (canManage).
 */
export function TestsSection({ projectId }: { projectId: number }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.tests(projectId, signal), [projectId]));
  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(tests) => (
        <div className="space-y-6">
          {!tests.canManage && <Notice>{copy.readOnly}</Notice>}
          {tests.canBypass && <Notice>{copy.bypassNote}</Notice>}
          <section className="space-y-2">
            <h3 className="text-sm font-semibold">{copy.confirmedTitle}</h3>
            {tests.confirmed ? <DefinitionView definition={tests.confirmed} /> : <p className="text-sm text-muted">{copy.none}</p>}
          </section>
          {tests.proposed && (
            <section className="space-y-2">
              <h3 className="text-sm font-semibold">{copy.proposedTitle}</h3>
              {tests.proposed.problems ? (
                <Notice tone="warn" title={copy.problems}>
                  <ul className="list-disc pl-4">{tests.proposed.problems.map((problem) => <li key={problem}>{problem}</li>)}</ul>
                </Notice>
              ) : <DefinitionView definition={tests.proposed} />}
            </section>
          )}
          {tests.canManage && <DefinitionForm key={JSON.stringify(tests.confirmed)} projectId={projectId} tests={tests} onSaved={reload} />}
          <GateForm key={tests.gateModeSetting ?? tests.gateMode} projectId={projectId} tests={tests} onSaved={reload} />
        </div>
      )}
    </ResourceView>
  );
}

function DefinitionView({ definition }: { definition: TestDefinitionView }) {
  return (
    <div className="space-y-1.5">
      <div className="flex flex-wrap items-center gap-2 text-xs text-muted">
        {definition.version !== null && <Badge variant="soft">{copy.version(definition.version)}</Badge>}
        <span>{copy.sources[definition.source] ?? definition.source}</span>
        {definition.folder && <span>{copy.folder(definition.folder)}</span>}
        <span>{copy.timeout(definition.timeoutMinutes)}</span>
      </div>
      <ol className="space-y-1">
        {definition.commands.map((command, index) => (
          <li key={index} className="rounded-md border border-line px-2 py-1 font-mono text-xs">{command}</li>
        ))}
      </ol>
    </div>
  );
}

function formOf(definition: TestDefinitionView | null) {
  return { commands: definition?.commands.join("\n") ?? "", folder: definition?.folder ?? "",
    timeoutMinutes: String(definition?.timeoutMinutes ?? 10) };
}

function DefinitionForm({ projectId, tests, onSaved }: { projectId: number; tests: ProjectTests; onSaved: () => void }) {
  const [form, setForm] = useState(formOf(tests.confirmed));
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(projectPageApi.confirmTests);
  const commands = form.commands.split("\n").map((line) => line.trim()).filter(Boolean);
  const proposal = tests.proposed && !tests.proposed.problems ? tests.proposed : null;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    const result = await run(projectId, { commands, timeoutMinutes: Number(form.timeoutMinutes),
      ...(form.folder.trim() ? { folder: form.folder.trim() } : {}) });
    if (result.ok) {
      setSaved(true);
      onSaved();
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4" noValidate aria-label={copy.confirm}>
      {proposal && (
        <Button type="button" variant="outline" size="sm" onClick={() => setForm(formOf(proposal))}>{copy.useProposal}</Button>
      )}
      <FormField id="testCommands" label={copy.commandsLabel}>
        <Textarea id="testCommands" rows={4} className="font-mono" value={form.commands}
                  onChange={(e) => setForm({ ...form, commands: e.target.value })} />
      </FormField>
      <div className="grid gap-4 sm:grid-cols-2">
        <FormField id="testFolder" label={copy.folderLabel}>
          <Input id="testFolder" value={form.folder} onChange={(e) => setForm({ ...form, folder: e.target.value })} />
        </FormField>
        <FormField id="testTimeout" label={copy.timeoutLabel}>
          <Input id="testTimeout" inputMode="numeric" value={form.timeoutMinutes}
                 onChange={(e) => setForm({ ...form, timeoutMinutes: e.target.value.replace(/\D/g, "") })} />
        </FormField>
      </div>
      <ApiErrorNotice error={error} />
      {saved && <Notice tone="ok">{copy.confirmed}</Notice>}
      <Button type="submit" disabled={pending || commands.length === 0}>{pending ? copy.confirming : copy.confirm}</Button>
    </form>
  );
}

function GateForm({ projectId, tests, onSaved }: { projectId: number; tests: ProjectTests; onSaved: () => void }) {
  const [mode, setMode] = useState(tests.gateModeSetting ?? "REQUIRED");
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(projectPageApi.changeTestGateMode);
  const label = (value: string) => copy.gateModes.find((option) => option.value === value)?.label ?? value;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    if ((await run(projectId, mode)).ok) {
      setSaved(true);
      onSaved();
    }
  }

  return (
    <form onSubmit={submit} className="space-y-3" noValidate aria-label={copy.gateTitle}>
      <h3 className="text-sm font-semibold">{copy.gateTitle}</h3>
      <p className="text-xs text-muted">{tests.confirmed ? copy.gateNow(label(tests.gateMode)) : copy.gateOffUntilConfirmed}</p>
      <div className="max-w-md">
        <FormField id="testGateMode" label={copy.gateLabel}>
          <Select id="testGateMode" options={copy.gateModes} value={mode} disabled={!tests.canManage}
                  onChange={(e) => setMode(e.target.value)} />
        </FormField>
      </div>
      <ApiErrorNotice error={error} />
      {saved && <Notice tone="ok">{copy.gateSaved}</Notice>}
      {tests.canManage && <Button type="submit" disabled={pending}>{copy.saveGate}</Button>}
    </form>
  );
}
