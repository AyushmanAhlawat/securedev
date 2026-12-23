import type { ReactNode } from "react";
import { NavLink } from "react-router-dom";
import { AppLayout } from "@/components/layout/app-layout";
import { EmptyState } from "@/components/ui/empty-state";
import { SETTINGS_PAGES } from "@/data/navigation";
import { canAny } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { cn } from "@/lib/utils";

/**
 * Settings pages: tabs for the pages this member may open. A page they may not open says so and its content (with its
 * data loading) is not rendered at all; the server refuses anyway.
 */
export function SettingsLayout({ page, title, subtitle, noAccess, children }: {
  page: (typeof SETTINGS_PAGES)[number]["id"];
  title: ReactNode;
  subtitle?: ReactNode;
  noAccess: string;
  children: ReactNode;
}) {
  const { me } = useSignedIn();
  const pages = SETTINGS_PAGES.filter((candidate) => canAny(me, candidate.permissions));
  const allowed = pages.some((candidate) => candidate.id === page);
  return (
    <AppLayout>
      <nav aria-label="Settings" className="mb-6 flex flex-wrap gap-2 border-b border-line">
        {pages.map((candidate) => (
          <NavLink key={candidate.id} to={candidate.to}
                   className={({ isActive }) => cn("-mb-px border-b-2 px-3 py-2 text-sm",
                     isActive ? "border-action font-semibold text-ink" : "border-transparent text-muted hover:text-ink")}>
            {candidate.label}
          </NavLink>
        ))}
      </nav>
      {allowed ? (
        <>
          <div className="mb-6">
            <h1 className="text-2xl font-bold tracking-tight">{title}</h1>
            {subtitle && <p className="mt-1 text-sm text-muted">{subtitle}</p>}
          </div>
          {children}
        </>
      ) : <EmptyState title={noAccess} />}
    </AppLayout>
  );
}
