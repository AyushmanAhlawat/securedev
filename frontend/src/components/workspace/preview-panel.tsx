import { type FormEvent, useCallback, useState } from "react";
import { workspaceApi } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { WORKSPACE_COPY } from "@/data/workspace-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = WORKSPACE_COPY.preview;

/**
 * App previews of this workspace (only when the project has them on). Opening one gets a one-time address that goes
 * straight into a new tab: it is never shown, stored or logged here.
 */
export function PreviewPanel({ workspaceId, retryLabel }: { workspaceId: string; retryLabel: string }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.previews(workspaceId, signal), [workspaceId]));
  const action = useApiAction(async (work: () => Promise<unknown>) => work());
  const [port, setPort] = useState("");
  const [blocked, setBlocked] = useState(false);
  const portNumber = Number(port);
  const portValid = Number.isInteger(portNumber) && portNumber >= 1024 && portNumber <= 65535;

  async function open(target: number) {
    setBlocked(false);
    // The tab opens inside the click (or the browser blocks it), then gets the address.
    const tab = window.open("", "_blank");
    if (!tab) {
      setBlocked(true);
      return;
    }
    tab.opener = null;
    const result = await action.run(async () => {
      const opened = await workspaceApi.openPreview(workspaceId, target);
      tab.location.replace(opened.previewUrl);
    });
    if (!result.ok) tab.close();
    reload();
  }

  async function close(target: number) {
    if ((await action.run(() => workspaceApi.closePreview(workspaceId, target))).ok) reload();
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    if (portValid) void open(portNumber);
  }

  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={retryLabel} onRetry={reload}>
      {(previews) => !previews.previewEnabled ? <p className="p-3 text-sm text-muted">{copy.off}</p> : (
        <div className="space-y-4 p-3 text-sm">
          <Button size="sm" variant="outline" onClick={reload}>{copy.refresh}</Button>
          {blocked && <Notice tone="warn">{copy.blocked}</Notice>}
          <ApiErrorNotice error={action.error} />
          {!previews.containerRunning ? <p className="text-muted">{copy.stopped}</p> : (
            <section className="space-y-2">
              <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">{copy.listening}</h3>
              {previews.listeningPorts.length === 0 ? <p className="text-muted">{copy.noneListening}</p> : (
                <ul className="flex flex-wrap gap-2">
                  {previews.listeningPorts.map((listening) => (
                    <li key={listening.port}>
                      <Button size="sm" variant="outline" disabled={action.pending} onClick={() => void open(listening.port)}>
                        {copy.open(listening.port)}{listening.localhostOnly ? ` (${copy.localhostOnly})` : ""}
                      </Button>
                    </li>
                  ))}
                </ul>
              )}
              <form onSubmit={submit} className="flex items-end gap-2" noValidate>
                <div className="w-32">
                  <FormField id="previewPort" label={copy.portLabel} error={port && !portValid ? copy.invalidPort : undefined}>
                    <Input id="previewPort" inputMode="numeric" value={port} onChange={(e) => setPort(e.target.value.replace(/\D/g, ""))} />
                  </FormField>
                </div>
                <Button type="submit" size="sm" disabled={action.pending || !portValid}>{copy.openPort}</Button>
              </form>
            </section>
          )}
          <section className="space-y-2">
            <h3 className="text-xs font-semibold uppercase tracking-wider text-muted">{copy.open_}</h3>
            {previews.previews.length === 0 ? <p className="text-muted">{copy.none}</p> : (
              <ul className="space-y-2">
                {previews.previews.map((preview) => (
                  <li key={preview.previewId} className="flex flex-wrap items-center gap-2 rounded-lg border border-line px-3 py-2">
                    <span className="font-mono">:{preview.port}</span>
                    <Badge variant={preview.state === "OPEN" ? "soft" : "bad"}>{copy.states[preview.state] ?? preview.state}</Badge>
                    <span className="text-xs text-muted">{copy.requests(preview.requestCount)}</span>
                    {preview.hint && <span className="w-full text-xs text-warn">{preview.hint}</span>}
                    <span className="ml-auto flex gap-1">
                      <Button size="sm" variant="ghost" disabled={action.pending} onClick={() => void open(preview.port)}>{copy.reopen}</Button>
                      <Button size="sm" variant="ghost" aria-label={copy.closeLabel(preview.port)} disabled={action.pending}
                              onClick={() => void close(preview.port)}>{copy.close}</Button>
                    </span>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </div>
      )}
    </ResourceView>
  );
}
