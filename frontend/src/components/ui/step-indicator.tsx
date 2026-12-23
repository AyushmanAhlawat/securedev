import { Check } from "lucide-react";
import { cn } from "@/lib/utils";

export type IndicatorStep = { id: string; label: string };

/** A horizontal list of steps: done ones ticked, the current one highlighted. */
export function StepIndicator({ steps, current }: { steps: readonly IndicatorStep[]; current: string }) {
  const currentIndex = steps.findIndex((step) => step.id === current);
  return (
    <ol className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm">
      {steps.map((step, index) => {
        const state = index < currentIndex ? "done" : index === currentIndex ? "current" : "next";
        return (
          <li key={step.id} aria-current={state === "current" ? "step" : undefined}
              className={cn("flex items-center gap-2", state === "next" ? "text-muted" : "text-ink")}>
            <span className={cn(
              "grid size-6 place-items-center rounded-full border text-xs font-bold",
              state === "done" && "border-action bg-action text-on-action",
              state === "current" && "border-action text-action",
              state === "next" && "border-line",
            )}>
              {state === "done" ? <Check className="size-3.5" aria-hidden="true" /> : index + 1}
            </span>
            <span className={cn(state === "current" && "font-semibold")}>{step.label}</span>
            {state === "done" && <span className="sr-only">(done)</span>}
          </li>
        );
      })}
    </ol>
  );
}
