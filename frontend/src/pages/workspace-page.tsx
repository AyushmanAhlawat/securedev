import { lazy, Suspense, useCallback, useEffect, useState, type ReactNode } from "react";
import { Link, useParams } from "react-router-dom";
import { FilePlus, FolderPlus, Pencil, Trash2 } from "lucide-react";
import { ApiError } from "@/api/client";
import type { ProjectOverview } from "@/api/project-page";
import { workspaceApi, type FileEntry, type WorkspaceState } from "@/api/workspace";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { BottomPanel } from "@/components/workspace/bottom-panel";
import { ChangesPanel } from "@/components/workspace/changes-panel";
import { EditorTabs } from "@/components/workspace/editor-tabs";
import { FileTree } from "@/components/workspace/file-tree";
import { QuickOpenDialog } from "@/components/workspace/quick-open-dialog";
import { SaveConflictDialog } from "@/components/workspace/save-conflict-dialog";
import { UpdateBanner } from "@/components/workspace/update-banner";
import { Watermark } from "@/components/workspace/watermark";
import { WorkspaceTopBar } from "@/components/workspace/workspace-top-bar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { LoadingState } from "@/components/ui/loading-state";
import { Notice } from "@/components/ui/notice";
import { PromptDialog } from "@/components/ui/prompt-dialog";
import { appConfig } from "@/config";
import { HOME_COPY } from "@/data/home-copy";
import { WORKSPACE_COPY as copy } from "@/data/workspace-copy";
import { PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";
import { parentOf, useFileTree } from "@/lib/use-file-tree";
import { useOpenFiles, type OpenFile } from "@/lib/use-open-files";
import { useWorkspaceOpening } from "@/lib/use-workspace-opening";
import { useWorkspaceViewState } from "@/lib/use-workspace-view-state";
import type { EditorPosition } from "@/components/workspace/code-editor";

const CodeEditor = lazy(() => import("@/components/workspace/code-editor"));

type FileDialog = { kind: "new-file"; folder: string } | { kind: "new-folder"; folder: string }
  | { kind: "rename"; entry: FileEntry } | { kind: "delete"; entry: FileEntry };

/** A name typed in the explorer: relative, no empty, "." or ".." parts (the server checks everything again). */
function nameProblem(name: string) {
  return name.startsWith("/") || name.endsWith("/") || name.split("/").some((part) => !part || part === "." || part === "..")
    ? copy.explorer.invalidName : null;
}

/** /workspace/:projectId — the member's own workspace of a project: explorer, tabs and editor. */
export function WorkspacePage() {
  const projectId = Number(useParams().projectId);
  const { opening, retry } = useWorkspaceOpening(projectId);
  const projectLink = `${appConfig.routes.project}/${projectId}`;
  switch (opening.kind) {
    case "loading": return <LoadingState label={copy.loading} fullScreen />;
    case "failed": return <Centered><ApiErrorNotice error={opening.failure} /><Button onClick={retry}>{copy.retry}</Button></Centered>;
    case "not-member": return <Centered><Notice>{copy.status.notMember}</Notice><BackToProject to={projectLink} /></Centered>;
    case "inactive": return <Centered><Notice tone="warn">{copy.status.inactive}</Notice><BackToProject to={projectLink} /></Centered>;
    case "preparing": return <Centered><LoadingState label={copy.status.preparing} /><p className="text-sm text-muted">{copy.status.preparingBody}</p></Centered>;
    case "prepare-failed": return (
      <Centered>
        <Notice tone="bad" title={copy.status.failed}>{copy.status.failedBody}</Notice>
        <Button onClick={retry}>{copy.retry}</Button>
      </Centered>
    );
    case "ready": return <WorkspaceScreen overview={opening.overview} workspace={opening.workspace} projectLink={projectLink} />;
  }
}

function Centered({ children }: { children: ReactNode }) {
  return <main className="mx-auto flex min-h-screen max-w-lg flex-col items-center justify-center gap-4 px-6 text-center">{children}</main>;
}

function BackToProject({ to }: { to: string }) {
  return <Button asChild variant="outline"><Link to={to}>{copy.status.openProject}</Link></Button>;
}

function WorkspaceScreen({ overview, workspace, projectLink }: { overview: ProjectOverview; workspace: WorkspaceState; projectLink: string }) {
  const { me } = useSignedIn();
  const workspaceId = workspace.workspaceId;
  const project = overview.project;
  const canWrite = overview.permissions.includes(PERMISSIONS.projectCodeWrite) && !project.readOnly;
  const policy = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.antiLeakPolicy(workspaceId, signal), [workspaceId]));
  // The project's copy limit and watermark may change meanwhile: read again whenever the window gets focus.
  const { reload: reloadPolicy } = policy;
  useEffect(() => {
    window.addEventListener("focus", reloadPolicy);
    return () => window.removeEventListener("focus", reloadPolicy);
  }, [reloadPolicy]);
  const sync = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.syncStatus(workspaceId, signal), [workspaceId]));
  // Until the project's policy is known, nothing may be copied.
  const copyLineLimit = policy.state.kind === "ready" ? policy.state.data.copyLineLimit : 0;
  const tree = useFileTree(workspaceId);
  const settings = useApiResource(useCallback((signal: AbortSignal) => workspaceApi.editorSettings(signal), []));
  const [autosaveChoice, setAutosaveChoice] = useState<boolean | null>(null);
  // Autosave is on unless the member turned it off (stored on the server).
  const autosaveOn = autosaveChoice ?? (settings.state.kind === "ready" ? settings.state.data.autosave : true);
  /** Saves and file actions bump it: the changes list reads again (never on a timer). */
  const [changesKey, setChangesKey] = useState(0);
  const changed = useCallback(() => setChangesKey((value) => value + 1), []);
  const tabs = useOpenFiles(workspaceId, { autosave: canWrite && autosaveOn, onSaved: changed });
  const view = useWorkspaceViewState(workspaceId, tabs,
    { sidebar: "files", bottomTab: canWrite ? "terminal" : "services", bottomHidden: false });
  const sidebar = view.panel.sidebar;
  const setSidebar = (next: "files" | "changes") => view.setPanel((layout) => ({ ...layout, sidebar: next }));
  const [selected, setSelected] = useState<FileEntry | null>(null);
  const [dialog, setDialog] = useState<FileDialog | null>(null);
  const [closing, setClosing] = useState<OpenFile | null>(null);
  const [quickOpen, setQuickOpen] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const fileAction = useApiAction(async (work: () => Promise<unknown>) => work());
  const [changeCount, setChangeCount] = useState<number | null>(null);
  const active = tabs.files.find((file) => file.path === tabs.activePath) ?? null;
  const { save } = tabs;

  const onCopyBlocked = useCallback(() => {
    setNotice(copy.copyBlocked(copyLineLimit));
    workspaceApi.reportSecurityEvent(workspaceId, "COPY_BLOCKED").catch(() => undefined);
  }, [copyLineLimit, workspaceId]);

  // Ctrl/Cmd+S saves the open file (never the browser's "save page"); Ctrl/Cmd+P opens a file by name.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (!(event.ctrlKey || event.metaKey)) return;
      const key = event.key.toLowerCase();
      if (key === "s") {
        event.preventDefault();
        if (canWrite && tabs.activePath) void save(tabs.activePath);
      } else if (key === "p") {
        event.preventDefault();
        setQuickOpen(true);
      }
    };
    window.addEventListener("keydown", onKey, true);
    return () => window.removeEventListener("keydown", onKey, true);
  }, [canWrite, save, tabs.activePath]);

  // Unsaved changes: the browser asks before the page is left.
  const unsaved = tabs.files.some((file) => file.content !== file.savedContent);
  useEffect(() => {
    if (!unsaved) return;
    const onLeave = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", onLeave);
    return () => window.removeEventListener("beforeunload", onLeave);
  }, [unsaved]);

  const targetFolder = !selected ? "" : selected.type === "DIRECTORY" ? selected.path : parentOf(selected.path);

  async function runFileDialog(value?: string) {
    if (!dialog) return;
    const result = await fileAction.run(async () => {
      if (dialog.kind === "new-file" || dialog.kind === "new-folder") {
        const path = dialog.folder ? `${dialog.folder}/${value}` : value!;
        if (dialog.kind === "new-file") await workspaceApi.createFile(workspaceId, path);
        else await workspaceApi.createFolder(workspaceId, path);
        await tree.refresh(dialog.folder);
        tree.expand(dialog.folder);
        if (dialog.kind === "new-file") void tabs.open(path);
      } else if (dialog.kind === "rename") {
        const from = dialog.entry.path;
        const folder = parentOf(from);
        const to = folder ? `${folder}/${value}` : value!;
        await workspaceApi.rename(workspaceId, from, to);
        tabs.renamed(from, to);
        await tree.refresh(folder);
        if (parentOf(to) !== folder) await tree.refresh(parentOf(to));
        setSelected(null);
      } else {
        await workspaceApi.remove(workspaceId, dialog.entry.path, dialog.entry.type === "DIRECTORY");
        tabs.deleted(dialog.entry.path);
        await tree.refresh(parentOf(dialog.entry.path));
        setSelected(null);
      }
    });
    if (result.ok) {
      setDialog(null);
      changed();
    }
  }

  // A discard or an update changed files on disk: the explorer and open files without edits read them again.
  const { refreshLoaded } = tree;
  const { reloadUnchanged } = tabs;
  const filesChanged = useCallback(() => {
    void refreshLoaded();
    void reloadUnchanged();
  }, [refreshLoaded, reloadUnchanged]);
  const { reload: reloadSync } = sync;

  const watermarkText = (time: string) => copy.watermark(me.user.displayName ?? me.user.email ?? "", me.company.name, time);
  const explorerButton = (label: string, icon: ReactNode, onClick: () => void, disabled = false) => (
    <Button size="sm" variant="ghost" className="size-8 p-0" aria-label={label} title={label} disabled={disabled} onClick={onClick}>{icon}</Button>
  );

  return (
    <div className="flex h-screen flex-col bg-ground text-ink print:hidden">
      <WorkspaceTopBar backTo={projectLink} backLabel={copy.back} title={project.name}
                       branch={sync.state.kind === "ready" ? sync.state.data.currentBranchName : null}
                       badges={
                         <>
                           <Badge variant="soft">{HOME_COPY.projects.workspace[project.workspaceStatus] ?? project.workspaceStatus}</Badge>
                           {project.folder && <Badge>{copy.topBar.folder(project.folder)}</Badge>}
                           {!canWrite && <Badge>{copy.topBar.readOnly}</Badge>}
                           {sync.state.kind === "ready" && sync.state.data.commitsBehind > 0 && (
                             <Badge variant="outline">{copy.topBar.behind(sync.state.data.commitsBehind)}</Badge>)}
                         </>
                       } />
      {canWrite && sync.state.kind === "ready" && sync.state.data.commitsBehind > 0 && (
        <UpdateBanner workspaceId={workspaceId} defaultBranch={sync.state.data.defaultBranchName} githubLinked={me.user.githubLogin !== null}
                      commitsBehind={sync.state.data.commitsBehind}
                      onUpdated={() => { filesChanged(); reloadSync(); changed(); }} />
      )}
      <div className="flex min-h-0 flex-1">
        <aside className="flex w-64 shrink-0 flex-col border-r border-line bg-panel">
          <div role="tablist" aria-label={copy.sidebar.label} className="flex border-b border-line">
            {(["files", "changes"] as const).map((id) => (
              <button key={id} type="button" role="tab" aria-selected={sidebar === id} onClick={() => setSidebar(id)}
                      className={sidebar === id ? "flex-1 border-b-2 border-action py-1.5 text-xs font-semibold" : "flex-1 py-1.5 text-xs text-muted hover:text-ink"}>
                {id === "files" ? copy.sidebar.files : copy.sidebar.changes(changeCount)}
              </button>
            ))}
          </div>
          {sidebar === "changes" ? (
            <ChangesPanel workspaceId={workspaceId} canWrite={canWrite} githubLinked={me.user.githubLogin !== null} refreshKey={changesKey} copyLineLimit={copyLineLimit}
                          onCopyBlocked={onCopyBlocked} onCount={setChangeCount} onFilesChanged={filesChanged} onGitChanged={reloadSync} />
          ) : (<>
          <div className="flex items-center gap-1 border-b border-line px-3 py-1.5">
            <h2 className="flex-1 text-xs font-semibold uppercase tracking-wider text-muted">{copy.explorer.title}</h2>
            {canWrite && (
              <>
                {explorerButton(copy.explorer.newFile, <FilePlus className="size-4" aria-hidden="true" />,
                  () => setDialog({ kind: "new-file", folder: targetFolder }))}
                {explorerButton(copy.explorer.newFolder, <FolderPlus className="size-4" aria-hidden="true" />,
                  () => setDialog({ kind: "new-folder", folder: targetFolder }))}
                {explorerButton(copy.explorer.rename, <Pencil className="size-4" aria-hidden="true" />,
                  () => selected && setDialog({ kind: "rename", entry: selected }), !selected)}
                {explorerButton(copy.explorer.delete, <Trash2 className="size-4" aria-hidden="true" />,
                  () => selected && setDialog({ kind: "delete", entry: selected }), !selected)}
              </>
            )}
          </div>
          <div className="min-h-0 flex-1 overflow-y-auto">
            <FileTree folders={tree.folders} expanded={tree.expanded} selectedPath={selected?.path ?? null}
                      loadingLabel={copy.explorer.loading} emptyLabel={copy.explorer.empty}
                      onToggle={tree.toggle} onSelect={setSelected} onOpenFile={(path) => void tabs.open(path)} />
          </div>
          </>)}
        </aside>

        <main className="flex min-w-0 flex-1 flex-col">
          {tabs.files.length > 0 && (
            <EditorTabs files={tabs.files} activePath={tabs.activePath} unsavedLabel={copy.editor.unsaved}
                        closeLabel={copy.editor.close} onActivate={tabs.setActivePath}
                        onClose={(file) => (file.content !== file.savedContent ? setClosing(file) : tabs.close(file.path))} />
          )}
          <div className="relative min-h-0 flex-1">
            {policy.state.kind === "ready" && policy.state.data.watermarkEnabled && <Watermark text={watermarkText} />}
            <EditorArea active={active} openPaths={tabs.files.map((file) => file.path)} readOnly={!canWrite}
                        copyLineLimit={copyLineLimit} onChange={tabs.edit} onCopyBlocked={onCopyBlocked}
                        initialPositions={view.initialPositions} onViewChange={view.reportPosition} />
          </div>
          <BottomPanel workspaceId={workspaceId} projectId={project.projectId} canWrite={canWrite}
                       tab={view.panel.bottomTab} onTabChange={(next) => view.setPanel((layout) => ({ ...layout, bottomTab: next }))}
                       hidden={view.panel.bottomHidden} onHiddenChange={(next) => view.setPanel((layout) => ({ ...layout, bottomHidden: next }))}
                       canSeePackages={overview.permissions.includes(PERMISSIONS.auditView)} copyLineLimit={copyLineLimit} onCopyBlocked={onCopyBlocked}
                       watermark={policy.state.kind === "ready" && policy.state.data.watermarkEnabled ? watermarkText : null} />
          <footer className="flex min-h-8 flex-wrap items-center gap-3 border-t border-line bg-panel px-3 py-1 text-xs text-muted" role="status">
            {active && <span className="font-mono">{active.path}</span>}
            {active?.saveState === "saving" && <span>{copy.editor.saving}</span>}
            {active?.saveState === "saved" && active.content === active.savedContent && <span>{copy.editor.saved}</span>}
            {active?.saveState === "failed" && (
              <span className="flex items-center gap-1 text-warn">
                {copy.editor.notSaved}
                <Button size="sm" variant="ghost" className="h-6 px-2" onClick={() => void tabs.save(active.path)}>{copy.editor.retry}</Button>
              </span>
            )}
            {canWrite && (
              <Button size="sm" variant="ghost" className="ml-auto h-6 px-2" aria-label={copy.editor.autosaveLabel(autosaveOn)}
                      onClick={() => {
                        setAutosaveChoice(!autosaveOn);
                        workspaceApi.changeEditorSettings(!autosaveOn).catch(() => setAutosaveChoice(autosaveOn));
                      }}>
                {autosaveOn ? copy.editor.autosaveOn : copy.editor.autosaveOff}
              </Button>
            )}
            {!canWrite && <span>{copy.editor.readOnlyNote}</span>}
            {notice && <span className="text-warn">{notice}</span>}
            {active?.status === "ready" && active.failure !== undefined && <ApiErrorNotice error={active.failure} />}
          </footer>
        </main>
      </div>

      {dialog && (dialog.kind === "new-file" || dialog.kind === "new-folder" || dialog.kind === "rename") && (
        <PromptDialog open title={dialog.kind === "rename" ? copy.explorer.renameTitle(dialog.entry.name)
                        : dialog.kind === "new-file" ? copy.explorer.newFileTitle(dialog.folder) : copy.explorer.newFolderTitle(dialog.folder)}
                      label={copy.explorer.nameLabel} placeholder={copy.explorer.namePlaceholder}
                      initialValue={dialog.kind === "rename" ? dialog.entry.name : ""}
                      confirmLabel={dialog.kind === "rename" ? copy.explorer.save : copy.explorer.create} cancelLabel={copy.cancel}
                      pending={fileAction.pending} error={fileAction.error} validate={nameProblem}
                      onConfirm={(value) => void runFileDialog(value)} onCancel={() => setDialog(null)} />
      )}
      <ConfirmDialog open={dialog?.kind === "delete"}
                     title={dialog?.kind === "delete" ? (dialog.entry.type === "DIRECTORY"
                       ? copy.explorer.deleteFolderTitle(dialog.entry.name) : copy.explorer.deleteFileTitle(dialog.entry.name)) : ""}
                     body={dialog?.kind === "delete" && dialog.entry.type === "DIRECTORY" ? copy.explorer.deleteFolderBody : copy.explorer.deleteFileBody}
                     confirmLabel={copy.explorer.delete} cancelLabel={copy.cancel} pending={fileAction.pending} error={fileAction.error}
                     onConfirm={() => void runFileDialog()} onCancel={() => setDialog(null)} />
      <ConfirmDialog open={closing !== null} title={closing ? copy.editor.closeUnsavedTitle(closing.path.slice(closing.path.lastIndexOf("/") + 1)) : ""}
                     body={copy.editor.closeUnsavedBody} confirmLabel={copy.editor.closeAnyway} cancelLabel={copy.cancel}
                     pending={false} error={null}
                     onConfirm={() => { if (closing) tabs.close(closing.path); setClosing(null); }} onCancel={() => setClosing(null)} />
      <QuickOpenDialog open={quickOpen} files={tree.knownFiles} copy={copy.quickOpen}
                       onOpen={(path) => { setQuickOpen(false); void tabs.open(path); }} onClose={() => setQuickOpen(false)} />
      <SaveConflictDialog conflict={tabs.conflict} copy={{ ...copy.conflict, cancel: copy.cancel }} copyLineLimit={copyLineLimit}
                          loadingLabel={copy.editor.loadingFile} onKeepMine={() => void tabs.keepMine()} onUseTheirs={tabs.takeTheirs}
                          onCancel={tabs.dismissConflict} onCopyBlocked={onCopyBlocked} />
    </div>
  );
}

function EditorArea({ active, openPaths, readOnly, copyLineLimit, onChange, onCopyBlocked, initialPositions, onViewChange }: {
  active: OpenFile | null;
  openPaths: string[];
  readOnly: boolean;
  copyLineLimit: number;
  onChange: (path: string, value: string) => void;
  onCopyBlocked: () => void;
  initialPositions: Record<string, EditorPosition>;
  onViewChange: (path: string, position: EditorPosition) => void;
}) {
  if (!active) return <p className="p-6 text-sm text-muted">{copy.editor.empty}</p>;
  if (active.status === "loading") return <LoadingState label={copy.editor.loadingFile} />;
  if (active.status === "failed") {
    return (
      <div className="p-6">
        {active.failure instanceof ApiError && active.failure.status === 413
          ? <Notice tone="warn">{copy.editor.tooLarge}</Notice> : <ApiErrorNotice error={active.failure} />}
      </div>
    );
  }
  return (
    <Suspense fallback={<LoadingState label={copy.editor.loadingFile} />}>
      <CodeEditor path={active.path} value={active.content} openPaths={openPaths} readOnly={readOnly}
                  copyLineLimit={copyLineLimit} onChange={onChange} onCopyBlocked={onCopyBlocked}
                  initialPositions={initialPositions} onViewChange={onViewChange} />
    </Suspense>
  );
}
