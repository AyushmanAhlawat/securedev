import { type FormEvent, useCallback, useState } from "react";
import { Lock } from "lucide-react";
import { projectPageApi, type AntiLeakSettings } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { PreviewSection } from "@/components/project/preview-section";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.antiLeak;

/**
 * The project's anti-leak settings: what may be changed (with project.settings.manage), app preview (with
 * project.preview.manage), the protections that are always on, and what is coming later — all as the server says.
 */
export function AntiLeakSection({ projectId, canEditPreview }: { projectId: number; canEditPreview: boolean }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.antiLeak(projectId, signal), [projectId]));
  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(settings) => (
        <div className="space-y-6">
          <SettingsForm projectId={projectId} settings={settings} onSaved={reload} />
          <section className="space-y-2">
            <h3 className="text-sm font-semibold">{copy.preview}</h3>
            <PreviewSection projectId={projectId} canEdit={canEditPreview} />
          </section>
          <section className="space-y-2">
            <h3 className="text-sm font-semibold">{copy.alwaysOnTitle}</h3>
            <p className="text-xs text-muted">{copy.alwaysOnBody}</p>
            <ul className="space-y-1.5" aria-label={copy.alwaysOnTitle}>
              {settings.alwaysOn.map((key) => (
                <li key={key} className="flex items-center gap-2 text-sm">
                  <Lock className="size-3.5 text-muted" aria-hidden="true" />
                  <span>{copy.items[key] ?? key}</span>
                  <Badge>{copy.locked}</Badge>
                </li>
              ))}
            </ul>
          </section>
          <section className="space-y-2">
            <h3 className="text-sm font-semibold">{copy.comingLaterTitle}</h3>
            <ul className="space-y-1.5" aria-label={copy.comingLaterTitle}>
              {settings.comingLater.map((key) => (
                <li key={key} className="flex items-center gap-2 text-sm text-muted">
                  <input type="checkbox" disabled aria-label={copy.items[key] ?? key} />
                  <span>{copy.items[key] ?? key}</span>
                  <Badge>{copy.comingLater}</Badge>
                </li>
              ))}
            </ul>
          </section>
        </div>
      )}
    </ResourceView>
  );
}

function SettingsForm({ projectId, settings, onSaved }: { projectId: number; settings: AntiLeakSettings; onSaved: () => void }) {
  const [form, setForm] = useState({
    copyLineLimit: String(settings.copyLineLimit), watermarkEnabled: settings.watermarkEnabled,
    bulkReadDetectionEnabled: settings.bulkReadDetectionEnabled, bulkReadThreshold: String(settings.bulkReadThreshold),
  });
  const [saved, setSaved] = useState(false);
  const { run, pending, error } = useApiAction(projectPageApi.saveAntiLeak);
  const readOnly = !settings.canEdit;
  const limit = Number(form.copyLineLimit);
  const threshold = Number(form.bulkReadThreshold);
  const valid = Number.isInteger(limit) && limit >= 0 && limit <= 200 && Number.isInteger(threshold) && threshold >= 10 && threshold <= 10_000;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setSaved(false);
    const result = await run(projectId, { copyLineLimit: limit, watermarkEnabled: form.watermarkEnabled,
      bulkReadDetectionEnabled: form.bulkReadDetectionEnabled, bulkReadThreshold: threshold });
    if (result.ok) {
      setSaved(true);
      onSaved();
    }
  }

  return (
    <form onSubmit={submit} className="space-y-4" noValidate aria-label={copy.settings}>
      {readOnly && <Notice>{copy.readOnly}</Notice>}
      <div className="w-56">
        <FormField id="copyLineLimit" label={copy.copyLimit} hint={copy.copyLimitHint}>
          <Input id="copyLineLimit" inputMode="numeric" disabled={readOnly} value={form.copyLineLimit}
                 onChange={(e) => setForm({ ...form, copyLineLimit: e.target.value.replace(/\D/g, "") })} />
        </FormField>
      </div>
      <label className="flex items-center gap-2 text-sm">
        <input type="checkbox" disabled={readOnly} checked={form.watermarkEnabled}
               onChange={(e) => setForm({ ...form, watermarkEnabled: e.target.checked })} />
        {copy.watermark}
      </label>
      <label className="flex items-center gap-2 text-sm">
        <input type="checkbox" disabled={readOnly} checked={form.bulkReadDetectionEnabled}
               onChange={(e) => setForm({ ...form, bulkReadDetectionEnabled: e.target.checked })} />
        {copy.bulkRead}
      </label>
      <div className="w-56">
        <FormField id="bulkReadThreshold" label={copy.bulkReadThreshold} hint={copy.bulkReadHint}>
          <Input id="bulkReadThreshold" inputMode="numeric" disabled={readOnly || !form.bulkReadDetectionEnabled}
                 value={form.bulkReadThreshold} onChange={(e) => setForm({ ...form, bulkReadThreshold: e.target.value.replace(/\D/g, "") })} />
        </FormField>
      </div>
      <ApiErrorNotice error={error} />
      {saved && <Notice tone="ok">{copy.saved}</Notice>}
      {!readOnly && <Button type="submit" disabled={pending || !valid}>{pending ? copy.saving : copy.save}</Button>}
    </form>
  );
}
