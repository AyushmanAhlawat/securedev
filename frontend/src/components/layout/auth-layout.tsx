import type { ReactNode } from "react";
import { Link } from "react-router-dom";
import { GridPattern } from "@/components/ui/border-beam";
import { Logo } from "@/components/layout/logo";
import { ThemeMenu } from "@/components/layout/theme-menu";
import { AUTH_POINTS } from "@/data/auth-copy";

/** The two-column frame of every sign-up / sign-in step; pages pass the title and the form. */
export function AuthLayout({ title, subtitle, step, children, footer }: {
  title: ReactNode;
  subtitle?: ReactNode;
  step?: { current: number; total: number };
  children: ReactNode;
  footer?: ReactNode;
}) {
  return (
    <div className="grid min-h-screen lg:grid-cols-2">
      <aside className="relative hidden overflow-hidden border-r border-line bg-panel lg:flex lg:flex-col lg:justify-between lg:p-12">
        <GridPattern />
        <div className="relative"><Logo /></div>
        <div className="relative max-w-md">
          <h2 className="text-3xl font-bold tracking-tight">Your code, shared safely.</h2>
          <ul className="mt-8 space-y-5">
            {AUTH_POINTS.map((point) => (
              <li key={point.text} className="flex gap-3 text-muted">
                <point.icon className="mt-0.5 size-5 shrink-0 text-action" aria-hidden="true" />
                {point.text}
              </li>
            ))}
          </ul>
        </div>
        <p className="relative text-xs text-muted">© 2026 secureDev</p>
      </aside>

      <main className="flex flex-col px-6 py-8 sm:px-12">
        <div className="flex items-center justify-between">
          <span className="lg:hidden"><Logo /></span>
          <span className="ml-auto"><ThemeMenu /></span>
        </div>
        <div className="mx-auto flex w-full max-w-sm flex-1 flex-col justify-center py-12">
          {step && <p className="text-xs font-semibold uppercase tracking-wider text-action">Step {step.current} of {step.total}</p>}
          <h1 className="mt-2 text-3xl font-bold tracking-tight">{title}</h1>
          {subtitle && <p className="mt-3 text-muted">{subtitle}</p>}
          <div className="mt-8">{children}</div>
          {footer && <div className="mt-8">{footer}</div>}
        </div>
        <Link to="/" className="text-center text-sm text-muted hover:text-ink">← Back to home</Link>
      </main>
    </div>
  );
}
