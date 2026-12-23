import { useEffect, useRef } from "react";
import { guardCopies } from "@/lib/copy-guard";
import { editorTheme, languageOf, monaco, SAFE_EDITOR_OPTIONS } from "@/lib/monaco-setup";

export type CodeEditorProps = {
  /** The file shown; each open file keeps its own model (undo history) until it leaves openPaths. */
  path: string;
  value: string;
  openPaths: string[];
  readOnly: boolean;
  copyLineLimit: number;
  onChange: (path: string, value: string) => void;
  onCopyBlocked: () => void;
};

/** Monaco, bundled locally. File content stays in memory (its models), never in browser storage. */
export default function CodeEditor({ path, value, openPaths, readOnly, copyLineLimit, onChange, onCopyBlocked }: CodeEditorProps) {
  const box = useRef<HTMLDivElement>(null);
  const editor = useRef<monaco.editor.IStandaloneCodeEditor | null>(null);
  const models = useRef(new Map<string, monaco.editor.ITextModel>());
  const latest = useRef({ onChange, onCopyBlocked, copyLineLimit });
  useEffect(() => {
    latest.current = { onChange, onCopyBlocked, copyLineLimit };
  });

  useEffect(() => {
    const created = monaco.editor.create(box.current!, { ...SAFE_EDITOR_OPTIONS, theme: editorTheme() });
    editor.current = created;
    const changes = created.onDidChangeModelContent(() => {
      const model = created.getModel();
      const modelPath = [...models.current.entries()].find(([, candidate]) => candidate === model)?.[0];
      if (model && modelPath) latest.current.onChange(modelPath, model.getValue());
    });
    const stopGuard = guardCopies(box.current!, () => {
      const model = created.getModel();
      return model ? (created.getSelections() ?? []).map((selection) => model.getValueInRange(selection)).join("\n") : "";
    }, () => latest.current.copyLineLimit, () => latest.current.onCopyBlocked());
    const ownModels = models.current;
    return () => {
      stopGuard();
      changes.dispose();
      created.dispose();
      ownModels.forEach((model) => model.dispose());
      ownModels.clear();
    };
  }, []);

  useEffect(() => {
    let model = models.current.get(path);
    if (!model) {
      model = monaco.editor.createModel(value, languageOf(path));
      models.current.set(path, model);
    } else if (model.getValue() !== value) {
      model.setValue(value); // replaced from outside (e.g. "use the file as it is now")
    }
    if (editor.current?.getModel() !== model) editor.current?.setModel(model);
  }, [path, value]);

  useEffect(() => {
    editor.current?.updateOptions({ readOnly, domReadOnly: readOnly });
  }, [readOnly]);

  useEffect(() => {
    for (const [modelPath, model] of models.current) {
      if (!openPaths.includes(modelPath)) {
        model.dispose();
        models.current.delete(modelPath);
      }
    }
  }, [openPaths]);

  return <div ref={box} className="h-full w-full" data-testid="code-editor" />;
}
