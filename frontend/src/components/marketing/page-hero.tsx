import type { ReactNode } from "react";
import { GridPattern } from "@/components/ui/border-beam";

/**
 * The same hero on every public page so they feel like one site: grid background,
 * eyebrow, title, subtitle, actions.
 */
export function PageHero({
  eyebrow,
  title,
  subtitle,
  actions,
  children,
}: {
  eyebrow: string;
  title: ReactNode;
  subtitle: ReactNode;
  actions?: ReactNode;
  children?: ReactNode;
}) {
  return (
    <section className="relative overflow-hidden border-b border-line">
      <GridPattern />
      <div className="relative mx-auto max-w-6xl px-4 pb-20 pt-20 sm:px-6 sm:pt-28">
        <div className="mx-auto max-w-3xl text-center animate-fade-up">
          <p className="inline-flex items-center gap-2 rounded-full border border-line bg-panel/80 px-3 py-1 text-xs font-medium text-muted backdrop-blur">
            <span className="size-1.5 rounded-full bg-action" aria-hidden="true" />
            {eyebrow}
          </p>
          <h1 className="mt-6 text-4xl font-bold tracking-tight text-balance sm:text-6xl">{title}</h1>
          <p className="mx-auto mt-6 max-w-2xl text-lg text-muted text-pretty">{subtitle}</p>
          {actions && <div className="mt-9 flex flex-wrap justify-center gap-3">{actions}</div>}
        </div>
        {children && <div className="mx-auto mt-16 max-w-4xl">{children}</div>}
      </div>
    </section>
  );
}

/** Section heading used inside pages. */
export function SectionHeading({ eyebrow, title, text, center }: { eyebrow: string; title: ReactNode; text?: ReactNode; center?: boolean }) {
  return (
    <div className={center ? "mx-auto max-w-2xl text-center" : "max-w-2xl"}>
      <p className="text-sm font-semibold uppercase tracking-wider text-action">{eyebrow}</p>
      <h2 className="mt-3 text-3xl font-bold tracking-tight text-balance sm:text-4xl">{title}</h2>
      {text && <p className="mt-4 text-muted text-pretty">{text}</p>}
    </div>
  );
}
