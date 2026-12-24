import { lazy, Suspense, useState } from "react";
import { ChevronDown, ChevronUp, Plus, X } from "lucide-react";
import { LoadingState } from "@/components/ui/loading-state";
import { Button } from "@/components/ui/button";
import { PackageRequests } from "@/components/workspace/package-requests";
import { PreviewPanel } from "@/components/workspace/preview-panel";
import { ServicesStatus } from "@/components/workspace/services-status";
import { SetupLogView } from "@/components/workspace/setup-log-view";
import { TestsPanel } from "@/components/workspace/tests-panel";
import { Watermark } from "@/components/workspace/watermark";
import { appConfig } from "@/config";
import { WORKSPACE_COPY as copy } from "@/data/workspace-copy";
import { cn } from "@/lib/utils";

const TerminalView = lazy(() => import("@/components/workspace/terminal-view"));

/**
 * Below the editor: terminals (writers only, up to the limit, each stays connected when hidden), services, setup,
 * tests (Feature T), app previews (writers) and the workspace's package downloads (audit.view).
 */
export function BottomPanel({ workspaceId, projectId, canWrite, canSeePackages, copyLineLimit, onCopyBlocked, watermark,
                              tab, onTabChange, hidden, onHiddenChange }: {
  workspaceId: string;
  projectId: number;
  canWrite: boolean;
  canSeePackages: boolean;
  /** "terminal", "services", "setup", "tests", "preview" or "packages" (the page keeps it, to restore it after a reload). */
  tab: string;
  onTabChange: (tab: string) => void;
  hidden: boolean;
  onHiddenChange: (hidden: boolean) => void;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  /** null when the project's watermark is off. */
  watermark: ((time: string) => string) | null;
}) {
  const [terminals, setTerminals] = useState<number[]>(canWrite ? [1] : []);
  const [nextTerminal, setNextTerminal] = useState(2);
  const [shownTerminal, setShownTerminal] = useState(1);
  const shown = terminals.includes(shownTerminal) ? shownTerminal : terminals[0];
  const allowed = (id: string) => (id === "terminal" || id === "preview" ? canWrite : id === "packages" ? canSeePackages : true);
  const logical = allowed(tab) && !(tab === "terminal" && shown === undefined) ? tab : "services";
  const active = logical === "terminal" ? `terminal-${shown}` : logical;
  const setActive = (id: string) => {
    if (id.startsWith("terminal-")) {
      setShownTerminal(Number(id.slice("terminal-".length)));
      onTabChange("terminal");
    } else {
      onTabChange(id);
    }
  };
  const setHidden = (next: boolean | ((current: boolean) => boolean)) =>
    onHiddenChange(typeof next === "function" ? next(hidden) : next);
  const atLimit = terminals.length >= appConfig.workspace.maxTerminals;

  function addTerminal() {
    setTerminals((current) => [...current, nextTerminal]);
    setActive(`terminal-${nextTerminal}`);
    setNextTerminal((value) => value + 1);
  }

  function closeTerminal(number: number) {
    const rest = terminals.filter((candidate) => candidate !== number);
    setTerminals(rest);
    if (active === `terminal-${number}`) setActive(rest.length ? `terminal-${rest[rest.length - 1]}` : "services");
  }

  const tabButton = (id: string, label: string, onClose?: () => void, closeLabel?: string) => (
    <div key={id} className={cn("flex shrink-0 items-center border-r border-line", active === id ? "bg-ground text-ink" : "text-muted")}>
      <button type="button" role="tab" aria-selected={active === id} className="px-3 py-1.5 text-xs"
              onClick={() => { setActive(id); setHidden(false); }}>{label}</button>
      {onClose && (
        <button type="button" aria-label={closeLabel} className="mr-1 rounded p-0.5 hover:bg-selected" onClick={onClose}>
          <X className="size-3" aria-hidden="true" />
        </button>
      )}
    </div>
  );

  return (
    <section aria-label={copy.panel.label} className={cn("flex flex-col border-t border-line bg-panel", hidden ? "" : "h-72")}>
      <div className="flex items-center">
        <div role="tablist" aria-label={copy.panel.label} className="flex min-w-0 flex-1 overflow-x-auto">
          {terminals.map((number) => tabButton(`terminal-${number}`, copy.panel.terminal(number), () => closeTerminal(number),
            copy.panel.closeTerminal(number)))}
          {canWrite && (
            <Button size="sm" variant="ghost" className="size-7 shrink-0 p-0" aria-label={copy.panel.newTerminal}
                    title={atLimit ? copy.terminal.limit(appConfig.workspace.maxTerminals) : copy.panel.newTerminal}
                    disabled={atLimit} onClick={addTerminal}>
              <Plus className="size-3.5" aria-hidden="true" />
            </Button>
          )}
          {tabButton("services", copy.panel.services)}
          {tabButton("setup", copy.panel.setup)}
          {tabButton("tests", copy.panel.tests)}
          {canWrite && tabButton("preview", copy.panel.preview)}
          {canSeePackages && tabButton("packages", copy.panel.packages)}
        </div>
        <Button size="sm" variant="ghost" className="size-7 p-0" aria-label={hidden ? copy.panel.show : copy.panel.hide}
                onClick={() => setHidden((value) => !value)}>
          {hidden ? <ChevronUp className="size-4" aria-hidden="true" /> : <ChevronDown className="size-4" aria-hidden="true" />}
        </Button>
      </div>
      <div className={cn("relative min-h-0 flex-1 overflow-hidden", hidden && "hidden")}>
        {terminals.map((number) => (
          <div key={number} className={cn("absolute inset-0", active !== `terminal-${number}` && "invisible")}>
            {watermark && <Watermark text={watermark} />}
            <Suspense fallback={<LoadingState label={copy.terminal.connecting} />}>
              <TerminalView workspaceId={workspaceId} visible={active === `terminal-${number}` && !hidden}
                            copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked} copy={copy.terminal} />
            </Suspense>
          </div>
        ))}
        {active === "services" && (
          <div className="absolute inset-0 overflow-auto"><ServicesStatus workspaceId={workspaceId} copy={{ ...copy.services, retry: copy.retry }} /></div>
        )}
        {active === "preview" && (
          <div className="absolute inset-0 overflow-auto"><PreviewPanel workspaceId={workspaceId} retryLabel={copy.retry} /></div>
        )}
        {active === "packages" && (
          <div className="absolute inset-0 overflow-auto"><PackageRequests projectId={projectId} workspaceId={workspaceId} retryLabel={copy.retry} /></div>
        )}
        {active === "tests" && (
          <div className="absolute inset-0 overflow-auto">
            <TestsPanel workspaceId={workspaceId} canRun={canWrite} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked}
                        copy={{ ...copy.tests, retry: copy.retry }} />
          </div>
        )}
        {active === "setup" && (
          <div className="absolute inset-0 overflow-auto">
            <SetupLogView workspaceId={workspaceId} canRun={canWrite} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked}
                          copy={{ ...copy.setup, retry: copy.retry }} />
          </div>
        )}
      </div>
    </section>
  );
}
