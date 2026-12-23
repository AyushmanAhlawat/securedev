import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import { ArrowLeft, GitBranch } from "lucide-react";

/** The workspace's top line: back to the project, its name, branch and badges. */
export function WorkspaceTopBar({ backTo, backLabel, title, branch, badges }: {
  backTo: string;
  backLabel: string;
  title: string;
  branch: string | null;
  badges: ReactNode;
}) {
  return (
    <header className="flex flex-wrap items-center gap-3 border-b border-line bg-panel px-4 py-2.5">
      <Link to={backTo} className="flex items-center gap-1 text-sm text-muted hover:text-ink">
        <ArrowLeft className="size-4" aria-hidden="true" /> {backLabel}
      </Link>
      <h1 className="min-w-0 truncate text-[15px] font-semibold">{title}</h1>
      {branch && (
        <span className="flex items-center gap-1 font-mono text-xs text-muted">
          <GitBranch className="size-3.5" aria-hidden="true" /> {branch}
        </span>
      )}
      <div className="flex flex-wrap gap-1.5">{badges}</div>
    </header>
  );
}
