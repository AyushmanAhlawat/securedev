import { useEffect, useRef } from "react";
import { guardCopies } from "@/lib/copy-guard";
import { editorTheme, languageOf, monaco, SAFE_EDITOR_OPTIONS } from "@/lib/monaco-setup";

export type CodeDiffProps = {
  path: string;
  original: string;
  modified: string;
  copyLineLimit: number;
  onCopyBlocked: () => void;
};

/** Read-only side-by-side comparison, with the same copy limit as the editor. */
export default function CodeDiff({ path, original, modified, copyLineLimit, onCopyBlocked }: CodeDiffProps) {
  const box = useRef<HTMLDivElement>(null);
  const latest = useRef({ onCopyBlocked, copyLineLimit });
  useEffect(() => {
    latest.current = { onCopyBlocked, copyLineLimit };
  });

  useEffect(() => {
    const diff = monaco.editor.createDiffEditor(box.current!, {
      ...SAFE_EDITOR_OPTIONS, readOnly: true, domReadOnly: true, originalEditable: false, theme: editorTheme(),
    });
    const language = languageOf(path);
    const originalModel = monaco.editor.createModel(original, language);
    const modifiedModel = monaco.editor.createModel(modified, language);
    diff.setModel({ original: originalModel, modified: modifiedModel });
    const stopGuard = guardCopies(box.current!, () => {
      const focused = [diff.getOriginalEditor(), diff.getModifiedEditor()].find((side) => side.hasTextFocus());
      const model = focused?.getModel();
      return focused && model ? (focused.getSelections() ?? []).map((selection) => model.getValueInRange(selection)).join("\n") : "";
    }, () => latest.current.copyLineLimit, () => latest.current.onCopyBlocked());
    return () => {
      stopGuard();
      diff.dispose();
      originalModel.dispose();
      modifiedModel.dispose();
    };
  }, [path, original, modified]);

  return <div ref={box} className="h-full w-full" data-testid="code-diff" />;
}
