/**
 * Anti-leak (H) in the browser: how many lines a copy holds, and whether the project's limit allows it. The limit
 * means what H's policy defines (WorkspaceAntiLeakPolicyResponse): the most lines copied at once, 0 = copying blocked.
 * The server-side limits stay the real protection; this is a deterrent.
 */
export function linesIn(text: string) {
  if (!text) return 0;
  const trimmed = text.endsWith("\n") ? text.slice(0, -1) : text;
  return trimmed.split("\n").length;
}

export function copyAllowed(text: string, copyLineLimit: number) {
  return copyLineLimit > 0 && linesIn(text) <= copyLineLimit;
}

/**
 * Watches an editor's box: a copy or cut over the limit is stopped before the editor handles it (onBlocked tells
 * the user and the server); nothing can be dragged out. Returns the clean-up.
 */
export function guardCopies(box: HTMLElement, selectedText: () => string, copyLineLimit: () => number,
                            onBlocked: () => void) {
  const onCopy = (event: ClipboardEvent) => {
    if (!copyAllowed(selectedText(), copyLineLimit())) {
      event.preventDefault();
      event.stopPropagation();
      onBlocked();
    }
  };
  const noDragOut = (event: DragEvent) => event.preventDefault();
  box.addEventListener("copy", onCopy, true);
  box.addEventListener("cut", onCopy, true);
  box.addEventListener("dragstart", noDragOut, true);
  return () => {
    box.removeEventListener("copy", onCopy, true);
    box.removeEventListener("cut", onCopy, true);
    box.removeEventListener("dragstart", noDragOut, true);
  };
}
