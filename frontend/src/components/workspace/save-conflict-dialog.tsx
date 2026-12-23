import { lazy, Suspense } from "react";
import type { SaveConflict } from "@/lib/use-open-files";
import { Button } from "@/components/ui/button";
import { Dialog } from "@/components/ui/dialog";
import { LoadingState } from "@/components/ui/loading-state";

const CodeDiff = lazy(() => import("@/components/workspace/code-diff"));

/** A save found the file changed: both versions side by side; the member chooses which one stays. */
export function SaveConflictDialog({ conflict, copy, copyLineLimit, loadingLabel, onKeepMine, onUseTheirs, onCancel, onCopyBlocked }: {
  conflict: SaveConflict | null;
  copy: { title: (name: string) => string; body: string; keepMine: string; useTheirs: string; cancel: string };
  copyLineLimit: number;
  loadingLabel: string;
  onKeepMine: () => void;
  onUseTheirs: () => void;
  onCancel: () => void;
  onCopyBlocked: () => void;
}) {
  const name = conflict ? conflict.path.slice(conflict.path.lastIndexOf("/") + 1) : "";
  return (
    <Dialog open={conflict !== null} wide title={copy.title(name)} onClose={onCancel} closeLabel={copy.cancel}
            footer={
              <>
                <Button variant="ghost" onClick={onCancel}>{copy.cancel}</Button>
                <Button variant="outline" onClick={onUseTheirs}>{copy.useTheirs}</Button>
                <Button onClick={onKeepMine}>{copy.keepMine}</Button>
              </>
            }>
      <p className="mb-3 text-sm text-muted">{copy.body}</p>
      {conflict && (
        <div className="h-[50vh] overflow-hidden rounded-lg border border-line">
          <Suspense fallback={<LoadingState label={loadingLabel} />}>
            <CodeDiff path={conflict.path} original={conflict.theirs.content} modified={conflict.mine}
                      copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} />
          </Suspense>
        </div>
      )}
    </Dialog>
  );
}
