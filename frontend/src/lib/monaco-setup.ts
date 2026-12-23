import * as monaco from "monaco-editor";
import EditorWorker from "monaco-editor/editor/editor.worker.js?worker";
import CssWorker from "monaco-editor/language/css/css.worker.js?worker";
import HtmlWorker from "monaco-editor/language/html/html.worker.js?worker";
import JsonWorker from "monaco-editor/language/json/json.worker.js?worker";
import TsWorker from "monaco-editor/language/typescript/ts.worker.js?worker";
import { THEMES } from "@/lib/theme";

/** Monaco and its workers come from this app's own bundle, never from a CDN. */
(self as unknown as { MonacoEnvironment: monaco.Environment }).MonacoEnvironment = {
  getWorker(_workerId: string, label: string) {
    if (label === "json") return new JsonWorker();
    if (label === "css" || label === "scss" || label === "less") return new CssWorker();
    if (label === "html" || label === "handlebars" || label === "razor") return new HtmlWorker();
    if (label === "typescript" || label === "javascript") return new TsWorker();
    return new EditorWorker();
  },
};

export { monaco };

/** The language Monaco knows for a file (by its name, then its extension); plain text otherwise. */
export function languageOf(path: string) {
  const name = path.slice(path.lastIndexOf("/") + 1).toLowerCase();
  const extension = name.includes(".") ? name.slice(name.lastIndexOf(".")) : "";
  const languages = monaco.languages.getLanguages();
  return languages.find((language) => language.filenames?.some((file) => file.toLowerCase() === name))?.id
    ?? languages.find((language) => extension && language.extensions?.includes(extension))?.id
    ?? "plaintext";
}

/** The editor follows the app's theme (dark or light). */
export function editorTheme() {
  const theme = THEMES.find((candidate) => candidate.id === document.documentElement.dataset.theme);
  return theme?.mode === "Light" ? "vs" : "vs-dark";
}

/** Editor options every SecureDev editor shares: no drag and drop, no context menu, no whole-line copy. */
export const SAFE_EDITOR_OPTIONS: monaco.editor.IEditorOptions = {
  automaticLayout: true,
  minimap: { enabled: false },
  dragAndDrop: false,
  contextmenu: false,
  emptySelectionClipboard: false,
  copyWithSyntaxHighlighting: false,
  fontSize: 13,
  scrollBeyondLastLine: false,
};
