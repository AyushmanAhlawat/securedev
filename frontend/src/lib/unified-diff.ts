/**
 * The changes view shows two versions side by side, but the server sends one unified diff (`git diff HEAD -- path`).
 * The committed version is rebuilt from the current file by applying the diff backwards. Returns null when that is
 * not possible (a binary file, or a diff that does not match the file); the view then shows the diff text.
 */
export function originalFromDiff(current: string, diffText: string): string | null {
  if (/^Binary files /m.test(diffText)) return null;
  const currentEndsWithNewline = current === "" || current.endsWith("\n");
  const currentLines = current === "" ? [] : (currentEndsWithNewline ? current.slice(0, -1) : current).split("\n");
  const original: string[] = [];
  let index = 0;
  let originalEndsWithNewline: boolean | null = null;
  let previousKind = "";
  let inHunk = false;

  for (const line of diffText.split("\n")) {
    const header = /^@@ -\d+(?:,\d+)? \+(\d+)(?:,(\d+))? @@/.exec(line);
    if (header) {
      const newStart = Number(header[1]);
      const newCount = header[2] === undefined ? 1 : Number(header[2]);
      const hunkStart = newCount === 0 ? newStart : newStart - 1;
      if (hunkStart < index || hunkStart > currentLines.length) return null;
      original.push(...currentLines.slice(index, hunkStart));
      index = hunkStart;
      inHunk = true;
      continue;
    }
    if (!inHunk) continue; // the "diff --git / --- / +++" header
    const kind = line[0];
    const text = line.slice(1);
    if (kind === " " || kind === "+") {
      if (currentLines[index] !== text) return null;
      if (kind === " ") original.push(text);
      index++;
    } else if (kind === "-") {
      original.push(text);
    } else if (kind === "\\") {
      // "\ No newline at end of file" belongs to the line before it.
      if (previousKind === " " || previousKind === "-") originalEndsWithNewline = false;
      else if (previousKind === "+" && originalEndsWithNewline === null) originalEndsWithNewline = true;
    } else if (line !== "") {
      return null;
    }
    previousKind = kind;
  }
  original.push(...currentLines.slice(index));
  if (original.length === 0) return "";
  const endsWithNewline = originalEndsWithNewline ?? currentEndsWithNewline;
  return original.join("\n") + (endsWithNewline ? "\n" : "");
}
