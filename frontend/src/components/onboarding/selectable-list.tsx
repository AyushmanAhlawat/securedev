import type { ReactNode } from "react";
import { cn } from "@/lib/utils";

export type SelectableItem = { id: string; title: ReactNode; detail?: ReactNode; tags?: ReactNode; disabled?: boolean };

/** A list of checkboxes, one per item; the page owns which ids are selected. */
export function SelectableList({ label, items, selected, onToggle }: {
  label: string;
  items: SelectableItem[];
  selected: ReadonlySet<string>;
  onToggle: (id: string) => void;
}) {
  return (
    <fieldset>
      <legend className="sr-only">{label}</legend>
      <ul className="divide-y divide-line rounded-xl border border-line bg-panel">
        {items.map((item) => (
          <li key={item.id}>
            <label className={cn("flex items-start gap-3 px-4 py-3", item.disabled ? "opacity-60" : "cursor-pointer hover:bg-selected/60")}>
              <input type="checkbox" className="mt-1 size-4 accent-[var(--sd-action)]"
                     checked={selected.has(item.id) || !!item.disabled} disabled={item.disabled}
                     onChange={() => onToggle(item.id)} />
              <span className="min-w-0 flex-1 [overflow-wrap:anywhere]">
                <span className="block font-semibold">{item.title}</span>
                {item.detail && <span className="mt-0.5 block font-mono text-xs text-muted">{item.detail}</span>}
              </span>
              {item.tags && <span className="flex max-w-[50%] flex-wrap justify-end gap-1.5">{item.tags}</span>}
            </label>
          </li>
        ))}
      </ul>
    </fieldset>
  );
}
