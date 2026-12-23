import { useEffect, useRef } from "react";
import { guardCopies } from "@/lib/copy-guard";
import { editorTheme, languageOf, monaco, SAFE_EDITOR_OPTIONS } from "@/lib/monaco-setup";

/** Where the cursor and the scroll are in one file (restored after a reload). */
export type EditorPosition = { line: number; column: number; scrollTop: number };

export type CodeEditorProps = {
  /** The file shown; each open file keeps its own model (undo history) until it leaves openPaths. */
  path: string;
  value: string;
  openPaths: string[];
  readOnly: boolean;
  copyLineLimit: number;
  onChange: (path: string, value: string) => void;
  onCopyBlocked: () => void;
  /** Positions from the saved view state, applied when a file is first shown. */
  initialPositions?: Record<string, EditorPosition>;
  onViewChange?: (path: string, position: EditorPosition) => void;
};

/** Monaco, bundled locally. File content stays in memory (its models), never in browser storage. */
export default function CodeEditor({ path, value, openPaths, readOnly, copyLineLimit, onChange, onCopyBlocked,
                                     initialPositions, onViewChange }: CodeEditorProps) {
  const box = useRef<HTMLDivElement>(null);
  const editor = useRef<monaco.editor.IStandaloneCodeEditor | null>(null);
  const models = useRef(new Map<string, monaco.editor.ITextModel>());
  /** Each open file's own cursor/scroll while switching tabs. */
  const views = useRef(new Map<string, monaco.editor.ICodeEditorViewState>());
  const latest = useRef({ onChange, onCopyBlocked, copyLineLimit, initialPositions, onViewChange });
  useEffect(() => {
    latest.current = { onChange, onCopyBlocked, copyLineLimit, initialPositions, onViewChange };
  });

  useEffect(() => {
    const created = monaco.editor.create(box.current!, { ...SAFE_EDITOR_OPTIONS, theme: editorTheme() });
    editor.current = created;
    const pathOf = (model: monaco.editor.ITextModel | null) =>
      [...models.current.entries()].find(([, candidate]) => candidate === model)?.[0];
    const changes = created.onDidChangeModelContent(() => {
      const model = created.getModel();
      const modelPath = pathOf(model);
      if (model && modelPath) latest.current.onChange(modelPath, model.getValue());
    });
    const reportView = () => {
      const modelPath = pathOf(created.getModel());
      const position = created.getPosition();
      if (modelPath && position) {
        latest.current.onViewChange?.(modelPath, { line: position.lineNumber, column: position.column,
          scrollTop: Math.max(0, Math.round(created.getScrollTop())) });
      }
    };
    const cursor = created.onDidChangeCursorPosition(reportView);
    const scroll = created.onDidScrollChange(reportView);
    const stopGuard = guardCopies(box.current!, () => {
      const model = created.getModel();
      return model ? (created.getSelections() ?? []).map((selection) => model.getValueInRange(selection)).join("\n") : "";
    }, () => latest.current.copyLineLimit, () => latest.current.onCopyBlocked());
    const ownModels = models.current;
    return () => {
      stopGuard();
      changes.dispose();
      cursor.dispose();
      scroll.dispose();
      created.dispose();
      ownModels.forEach((model) => model.dispose());
      ownModels.clear();
    };
  }, []);

  useEffect(() => {
    const shown = editor.current;
    let model = models.current.get(path);
    const firstTime = !model;
    if (!model) {
      model = monaco.editor.createModel(value, languageOf(path));
      models.current.set(path, model);
    } else if (model.getValue() !== value) {
      model.setValue(value); // replaced from outside (e.g. "use the file as it is now")
    }
    if (shown && shown.getModel() !== model) {
      const leaving = [...models.current.entries()].find(([, candidate]) => candidate === shown.getModel())?.[0];
      const leavingView = shown.saveViewState();
      if (leaving && leavingView) views.current.set(leaving, leavingView);
      shown.setModel(model);
      const back = views.current.get(path);
      const saved = latest.current.initialPositions?.[path];
      if (back) {
        shown.restoreViewState(back);
      } else if (firstTime && saved) {
        shown.setPosition({ lineNumber: saved.line, column: saved.column });
        shown.setScrollTop(saved.scrollTop);
      }
    }
  }, [path, value]);

  useEffect(() => {
    editor.current?.updateOptions({ readOnly, domReadOnly: readOnly });
  }, [readOnly]);

  useEffect(() => {
    for (const [modelPath, model] of models.current) {
      if (!openPaths.includes(modelPath)) {
        model.dispose();
        models.current.delete(modelPath);
        views.current.delete(modelPath);
      }
    }
  }, [openPaths]);

  return <div ref={box} className="h-full w-full" data-testid="code-editor" />;
}
