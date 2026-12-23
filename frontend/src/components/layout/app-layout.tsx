import { useState, type ReactNode } from "react";
import { AlertsBell } from "@/components/layout/alerts-bell";
import { Logo } from "@/components/layout/logo";
import { ThemeMenu } from "@/components/layout/theme-menu";
import { UserMenu } from "@/components/layout/user-menu";
import { InviteDialog } from "@/components/team/invite-dialog";
import { appConfig } from "@/config";
import { useSignedIn } from "@/lib/signed-in-context";

/** The signed-in app frame: logo, company name, theme and the account menu (invite, settings, sign-out). */
export function AppLayout({ children }: { children: ReactNode }) {
  const { me } = useSignedIn();
  const [inviting, setInviting] = useState(false);
  return (
    <div className="min-h-screen">
      <header className="flex flex-wrap items-center gap-4 border-b border-line bg-panel px-4 py-3 sm:px-6">
        <Logo to={appConfig.routes.home} />
        <span className="truncate text-sm text-muted">{me.company.name}</span>
        <div className="ml-auto flex items-center gap-3">
          <ThemeMenu />
          <AlertsBell />
          <UserMenu onInvite={() => setInviting(true)} />
        </div>
      </header>
      <div className="mx-auto max-w-[1440px] p-4 sm:p-6">{children}</div>
      <InviteDialog open={inviting} onClose={() => setInviting(false)} />
    </div>
  );
}
