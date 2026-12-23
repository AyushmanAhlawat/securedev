import { ChevronDown, ChevronRight, File, Folder } from "lucide-react";
import type { FileEntry } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import type { FolderState } from "@/lib/use-file-tree";
import { cn } from "@/lib/utils";

type FileTreeProps = {
  folders: Record<string, FolderState>;
  expanded: Set<string>;
  selectedPath: string | null;
  loadingLabel: string;
  emptyLabel: string;
  onToggle: (folder: string) => void;
  onSelect: (entry: FileEntry) => void;
  onOpenFile: (path: string) => void;
};

/** The explorer: folders open on click and list lazily; files open in a tab. */
export function FileTree(props: FileTreeProps) {
  return (
    <div role="tree" aria-label="Files" className="py-1 text-sm">
      <FolderEntries folder="" depth={0} {...props} />
    </div>
  );
}

function FolderEntries({ folder, depth, ...props }: FileTreeProps & { folder: string; depth: number }) {
  const state = props.folders[folder];
  const indent = { paddingLeft: `${depth * 14 + 10}px` };
  if (!state || state.status === "loading") return <p className="py-1 text-xs text-muted" style={indent}>{props.loadingLabel}</p>;
  if (state.status === "failed") return <div className="px-2 py-1"><ApiErrorNotice error={state.failure} /></div>;
  if (state.entries.length === 0) return <p className="py-1 text-xs text-muted" style={indent}>{props.emptyLabel}</p>;
  return (
    <ul role="group">
      {state.entries.map((entry) => {
        const isFolder = entry.type === "DIRECTORY";
        const open = isFolder && props.expanded.has(entry.path);
        return (
          <li key={entry.path} role="treeitem" aria-expanded={isFolder ? open : undefined} aria-selected={props.selectedPath === entry.path}>
            <button type="button" style={indent}
                    className={cn("flex w-full items-center gap-1.5 py-1 pr-2 text-left hover:bg-selected",
                      props.selectedPath === entry.path && "bg-selected font-semibold")}
                    onClick={() => { props.onSelect(entry); if (isFolder) props.onToggle(entry.path); else props.onOpenFile(entry.path); }}>
              {isFolder ? (open ? <ChevronDown className="size-3.5 shrink-0" aria-hidden="true" /> : <ChevronRight className="size-3.5 shrink-0" aria-hidden="true" />)
                : <span className="w-3.5 shrink-0" />}
              {isFolder ? <Folder className="size-4 shrink-0 text-action" aria-hidden="true" /> : <File className="size-4 shrink-0 text-muted" aria-hidden="true" />}
              <span className="truncate">{entry.name}</span>
            </button>
            {open && <FolderEntries {...props} folder={entry.path} depth={depth + 1} />}
          </li>
        );
      })}
    </ul>
  );
}
