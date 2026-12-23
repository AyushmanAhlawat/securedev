import { useCallback } from "react";
import { projectPageApi } from "@/api/project-page";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { ResourceView } from "@/components/ui/resource-view";
import { PROJECT_COPY } from "@/data/project-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROJECT_COPY.preview;

/** App preview on/off (off by default); project.preview.manage switches it (audited on the server). */
export function PreviewSection({ projectId, canEdit }: { projectId: number; canEdit: boolean }) {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => projectPageApi.preview(projectId, signal), [projectId]));
  const { run, pending, error } = useApiAction(projectPageApi.setPreview);
  return (
    <ResourceView state={state} loadingLabel={PROJECT_COPY.loading} retryLabel={PROJECT_COPY.retry} onRetry={reload}>
      {(preview) => (
        <div className="space-y-4">
          <p className="text-sm font-medium">{preview.previewEnabled ? copy.on : copy.off}</p>
          <ApiErrorNotice error={error} />
          {canEdit && (
            <Button variant={preview.previewEnabled ? "outline" : "default"} disabled={pending}
                    onClick={async () => { if ((await run(projectId, !preview.previewEnabled)).ok) reload(); }}>
              {pending ? copy.saving : preview.previewEnabled ? copy.turnOff : copy.turnOn}
            </Button>
          )}
        </div>
      )}
    </ResourceView>
  );
}
