import { useEffect, useRef } from "react";
import { guardCopies } from "@/lib/copy-guard";

/** A command log (setup, tests): read-only text whose copies follow the project's copy limit. */
export function GuardedLog({ text, emptyLabel, copyLineLimit, onCopyBlocked, label }: {
  text: string | null | undefined;
  emptyLabel: string;
  copyLineLimit: number;
  onCopyBlocked: () => void;
  label?: string;
}) {
  const box = useRef<HTMLPreElement>(null);
  const latest = useRef({ copyLineLimit, onCopyBlocked });
  useEffect(() => {
    latest.current = { copyLineLimit, onCopyBlocked };
  });
  useEffect(() => guardCopies(box.current!, () => window.getSelection()?.toString() ?? "", () => latest.current.copyLineLimit,
    () => latest.current.onCopyBlocked()), []);
  return (
    <pre ref={box} aria-label={label} className="max-h-72 overflow-auto rounded-lg border border-line bg-black p-3 font-mono text-xs text-white">
      {text || emptyLabel}
    </pre>
  );
}
