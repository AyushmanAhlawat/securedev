import { useId, type ReactNode } from "react";
import { cn } from "@/lib/utils";

export type TabItem = { id: string; label: ReactNode; badge?: number };

/** Tabs from data; the page owns which one is open and renders its panel. */
export function Tabs({ tabs, active, onChange, label, children }: {
  tabs: TabItem[];
  active: string;
  onChange: (id: string) => void;
  label: string;
  children: ReactNode;
}) {
  const baseId = useId();
  return (
    <div>
      <div role="tablist" aria-label={label} className="flex gap-1 border-b border-line px-3">
        {tabs.map((tab) => (
          <button key={tab.id} type="button" role="tab" id={`${baseId}-${tab.id}`} aria-selected={tab.id === active}
                  aria-controls={`${baseId}-panel`} onClick={() => onChange(tab.id)}
                  className={cn("-mb-px flex items-center gap-2 border-b-2 px-3 py-3 text-sm",
                    tab.id === active ? "border-action font-semibold text-ink" : "border-transparent text-muted hover:text-ink")}>
            {tab.label}
            {tab.badge ? <span className="rounded-full bg-action px-1.5 text-[11px] font-bold text-on-action">{tab.badge}</span> : null}
          </button>
        ))}
      </div>
      <div role="tabpanel" id={`${baseId}-panel`} aria-labelledby={`${baseId}-${active}`}>{children}</div>
    </div>
  );
}
