import type { ReactNode } from "react";
import { Button } from "@/components/ui/button";

export type ChoiceItem = { id: string; title: ReactNode; tags?: ReactNode; disabled?: boolean };

/** A list where each item has its own button; disabled items say why in their tags. */
export function ChoiceList({ items, actionLabel, pendingLabel, pendingId, onChoose }: {
  items: ChoiceItem[];
  actionLabel: string;
  pendingLabel: string;
  pendingId: string | null;
  onChoose: (id: string) => void;
}) {
  return (
    <ul className="divide-y divide-line rounded-xl border border-line bg-panel">
      {items.map((item) => (
        <li key={item.id} className="flex flex-wrap items-center gap-3 px-4 py-3">
          {/* Names never shrink under the badges: they break anywhere, the badges wrap, the button keeps its size. */}
          <span className="min-w-40 flex-[1_1_10rem] font-semibold [overflow-wrap:anywhere]">{item.title}</span>
          {item.tags && <span className="flex flex-wrap gap-1.5">{item.tags}</span>}
          <Button size="sm" className="shrink-0" variant={item.disabled ? "outline" : "default"}
                  disabled={item.disabled || pendingId !== null} onClick={() => onChoose(item.id)}>
            {pendingId === item.id ? pendingLabel : actionLabel}
          </Button>
        </li>
      ))}
    </ul>
  );
}
