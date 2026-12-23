import { useState } from "react";
import { Dialog } from "@/components/ui/dialog";
import { FormField } from "@/components/ui/form-field";
import { Input } from "@/components/ui/input";

const MAX_RESULTS = 50;

/** Ctrl/Cmd+P: pick a file by part of its path (from the folders listed so far). */
export function QuickOpenDialog({ open, files, copy, onOpen, onClose }: {
  open: boolean;
  files: string[];
  copy: { title: string; label: string; placeholder: string; hint: string; empty: string };
  onOpen: (path: string) => void;
  onClose: () => void;
}) {
  const [query, setQuery] = useState("");
  const needle = query.trim().toLowerCase();
  const matches = files.filter((path) => path.toLowerCase().includes(needle)).slice(0, MAX_RESULTS);
  function pick(path: string) {
    setQuery("");
    onOpen(path);
  }
  return (
    <Dialog open={open} title={copy.title} onClose={() => { setQuery(""); onClose(); }} closeLabel="Close">
      <form onSubmit={(event) => { event.preventDefault(); if (matches[0]) pick(matches[0]); }} className="space-y-3">
        <FormField id="quickOpen" label={copy.label} hint={copy.hint}>
          <Input id="quickOpen" autoFocus value={query} placeholder={copy.placeholder} onChange={(e) => setQuery(e.target.value)} />
        </FormField>
      </form>
      {matches.length === 0 ? <p className="mt-3 text-sm text-muted">{copy.empty}</p> : (
        <ul className="mt-3 max-h-72 overflow-y-auto rounded-lg border border-line">
          {matches.map((path) => (
            <li key={path}>
              <button type="button" className="w-full px-3 py-1.5 text-left font-mono text-xs hover:bg-selected" onClick={() => pick(path)}>{path}</button>
            </li>
          ))}
        </ul>
      )}
    </Dialog>
  );
}
