import { X } from "lucide-react";
import type { OpenFile } from "@/lib/use-open-files";
import { cn } from "@/lib/utils";

/** One tab per open file; a dot marks unsaved changes. */
export function EditorTabs({ files, activePath, unsavedLabel, closeLabel, onActivate, onClose }: {
  files: OpenFile[];
  activePath: string | null;
  unsavedLabel: string;
  closeLabel: (name: string) => string;
  onActivate: (path: string) => void;
  onClose: (file: OpenFile) => void;
}) {
  return (
    <div role="tablist" aria-label="Open files" className="flex overflow-x-auto border-b border-line bg-panel">
      {files.map((file) => {
        const name = file.path.slice(file.path.lastIndexOf("/") + 1);
        const unsaved = file.content !== file.savedContent;
        return (
          <div key={file.path} className={cn("flex shrink-0 items-center border-r border-line",
            file.path === activePath ? "bg-ground text-ink" : "text-muted")}>
            <button type="button" role="tab" aria-selected={file.path === activePath} title={file.path}
                    className="flex items-center gap-1.5 py-2 pl-3 pr-1 text-sm" onClick={() => onActivate(file.path)}>
              {name}
              {unsaved && <span className="size-2 rounded-full bg-action" aria-label={unsavedLabel} />}
            </button>
            <button type="button" aria-label={closeLabel(name)} className="mr-1 rounded p-1 hover:bg-selected" onClick={() => onClose(file)}>
              <X className="size-3.5" aria-hidden="true" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
