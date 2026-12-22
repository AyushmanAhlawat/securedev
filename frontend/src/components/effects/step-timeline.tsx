import { useEffect, useRef, useState, type ComponentType, type ReactNode } from "react";
import { Check } from "lucide-react";
import { cn } from "@/lib/utils";

export type Step = {
  title: string;
  body: ReactNode;
  icon?: ComponentType<{ className?: string }>;
  /** Optional small card shown beside the text on wide screens. */
  aside?: ReactNode;
};

/**
 * A vertical step list whose line fills as you scroll, like the checks list on a pull request:
 * steps above the middle of the screen turn into completed ticks, the next one is "current".
 * Same idea as Aceternity UI's Timeline, without framer-motion.
 */
export function StepTimeline({ steps }: { steps: Step[] }) {
  const listRef = useRef<HTMLOListElement>(null);
  const fillRef = useRef<HTMLDivElement>(null);
  const itemRefs = useRef<(HTMLLIElement | null)[]>([]);
  const [done, setDone] = useState(0);

  useEffect(() => {
    let raf = 0;
    const update = () => {
      raf = 0;
      const list = listRef.current;
      if (!list) return;
      const rect = list.getBoundingClientRect();
      const anchor = window.innerHeight * 0.55;
      const progress = Math.min(Math.max((anchor - rect.top) / rect.height, 0), 1);
      if (fillRef.current) fillRef.current.style.height = `${progress * 100}%`;
      const count = itemRefs.current.filter((el) => el && el.getBoundingClientRect().top + 20 <= anchor).length;
      setDone((d) => (d === count ? d : count));
    };
    const onScroll = () => { if (!raf) raf = requestAnimationFrame(update); };
    update();
    window.addEventListener("scroll", onScroll, { passive: true });
    window.addEventListener("resize", onScroll);
    return () => {
      cancelAnimationFrame(raf);
      window.removeEventListener("scroll", onScroll);
      window.removeEventListener("resize", onScroll);
    };
  }, []);

  return (
    <ol ref={listRef} className="relative">
      <div aria-hidden="true" className="absolute bottom-6 left-5 top-6 w-0.5 -translate-x-1/2 rounded bg-line">
        <div ref={fillRef} className="w-full rounded bg-gradient-to-b from-action to-context transition-[height] duration-150" style={{ height: 0 }} />
      </div>
      {steps.map((s, i) => {
        const state = i < done ? "done" : i === done ? "current" : "next";
        const Icon = s.icon;
        return (
          <li
            key={s.title}
            ref={(el) => { itemRefs.current[i] = el; }}
            className={cn("relative grid gap-6 pb-14 pl-16 last:pb-0", s.aside && "lg:grid-cols-[1fr_minmax(0,22rem)]")}
          >
            <span
              className={cn(
                "absolute left-0 top-0 grid size-10 place-items-center rounded-full border-2 font-mono text-sm font-bold transition-colors duration-300",
                state === "done" && "border-action bg-action text-on-action",
                state === "current" && "border-action bg-ground text-action ring-4 ring-action/20",
                state === "next" && "border-line bg-panel text-muted",
              )}
            >
              {state === "done" ? <Check className="size-5" aria-hidden="true" /> : i + 1}
              <span className="sr-only">{state === "done" ? " (completed)" : ""}</span>
            </span>
            <div className="pt-1.5">
              <p className={cn("text-xs font-semibold uppercase tracking-wider transition-colors", state === "next" ? "text-muted" : "text-action")}>
                Step {i + 1}
              </p>
              <h3 className="mt-1.5 flex items-center gap-2.5 text-xl font-semibold">
                {Icon && <Icon className="size-5 text-muted" aria-hidden="true" />}
                {s.title}
              </h3>
              <div className="mt-3 max-w-xl text-[15px] leading-relaxed text-muted">{s.body}</div>
            </div>
            {s.aside && <div className={cn("self-start transition-opacity duration-500", state === "next" ? "opacity-50" : "opacity-100")}>{s.aside}</div>}
          </li>
        );
      })}
    </ol>
  );
}
