import type { ReactNode } from "react";
import { SignOutButton } from "@/components/auth/sign-out-button";
import { Logo } from "@/components/layout/logo";
import { ThemeMenu } from "@/components/layout/theme-menu";
import { UserInitials } from "@/components/ui/user-initials";
import { appConfig } from "@/config";
import { HOME_COPY } from "@/data/home-copy";
import { useSignedIn } from "@/lib/signed-in-context";

/** The signed-in app frame: logo, company name, theme, the user's initials and sign-out (all from GET /me). */
export function AppLayout({ children }: { children: ReactNode }) {
  const { me } = useSignedIn();
  const name = me.user.displayName || me.user.githubLogin || me.user.email || "";
  return (
    <div className="min-h-screen">
      <header className="flex flex-wrap items-center gap-4 border-b border-line bg-panel px-4 py-3 sm:px-6">
        <Logo to={appConfig.routes.home} />
        <span className="truncate text-sm text-muted">{me.company.name}</span>
        <div className="ml-auto flex items-center gap-3">
          <ThemeMenu />
          <UserInitials name={name} label={HOME_COPY.signedInAs(name)} />
          <SignOutButton />
        </div>
      </header>
      <div className="mx-auto max-w-[1440px] p-4 sm:p-6">{children}</div>
    </div>
  );
}
