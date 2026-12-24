import { useId, type ReactNode } from "react";
import { cn } from "@/lib/utils";

export type TabItem = { id: string; label: ReactNode; badge?: number };

/**
 * Tabs from data; the page owns which one is open and renders its panel. Too many tabs scroll sideways in their own
 * strip: they never wrap and never make the page wider.
 */
export function Tabs({ tabs, active, onChange, label, children }: {
  tabs: TabItem[];
  active: string;
  onChange: (id: string) => void;
  label: string;
  children: ReactNode;
}) {
  const baseId = useId();
  return (
    <div className="min-w-0">
      <div role="tablist" aria-label={label} data-testid="tab-strip"
           className="flex min-w-0 gap-1 overflow-x-auto overflow-y-hidden whitespace-nowrap border-b border-line px-3 [scrollbar-width:thin]">
        {tabs.map((tab) => (
          <button key={tab.id} type="button" role="tab" id={`${baseId}-${tab.id}`} aria-selected={tab.id === active}
                  aria-controls={`${baseId}-panel`} onClick={() => onChange(tab.id)}
                  className={cn("-mb-px flex shrink-0 items-center gap-2 border-b-2 px-3 py-3 text-sm",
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
