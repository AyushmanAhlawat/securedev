import { useEffect, useRef, useState } from "react";
import { Link } from "react-router-dom";
import { LogOut, Settings, UserPlus } from "lucide-react";
import { UserInitials } from "@/components/ui/user-initials";
import { HOME_COPY } from "@/data/home-copy";
import { MENU_COPY as copy } from "@/data/team-copy";
import { SETTINGS_PAGES } from "@/data/navigation";
import { can, canAny, PERMISSIONS } from "@/lib/permissions";
import { useSignedIn } from "@/lib/signed-in-context";
import { useSignOut } from "@/lib/use-sign-out";

const ITEM = "flex w-full items-center gap-2.5 rounded-lg px-2.5 py-2 text-left text-sm text-ink hover:bg-selected";

/** The account menu: invite and settings pages only for those allowed (by permission), and sign-out. */
export function UserMenu({ onInvite }: { onInvite: () => void }) {
  const { me } = useSignedIn();
  const signOut = useSignOut();
  const [open, setOpen] = useState(false);
  const wrap = useRef<HTMLDivElement>(null);
  const name = me.user.displayName || me.user.githubLogin || me.user.email || "";
  const settings = SETTINGS_PAGES.filter((page) => canAny(me, page.permissions));

  useEffect(() => {
    if (!open) return;
    const onDown = (event: PointerEvent) => { if (!wrap.current?.contains(event.target as Node)) setOpen(false); };
    const onKey = (event: KeyboardEvent) => { if (event.key === "Escape") setOpen(false); };
    document.addEventListener("pointerdown", onDown);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("pointerdown", onDown);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  return (
    <div ref={wrap} className="relative">
      <button type="button" aria-haspopup="menu" aria-expanded={open} aria-label={copy.open(name)}
              onClick={() => setOpen((current) => !current)} className="rounded-full focus-visible:outline-2 focus-visible:outline-action">
        <UserInitials name={name} label={HOME_COPY.signedInAs(name)} />
      </button>
      {open && (
        <div role="menu" className="absolute right-0 z-50 mt-2 w-64 rounded-xl border border-line bg-panel p-1.5 shadow-2xl shadow-black/30">
          <p className="px-2.5 pb-2 pt-1 text-sm">
            <span className="block font-semibold [overflow-wrap:anywhere]">{name}</span>
            <span className="block text-xs text-muted">{me.company.name} · {me.roleName}</span>
          </p>
          {can(me, PERMISSIONS.membersInvite) && (
            <button type="button" role="menuitem" className={ITEM} onClick={() => { setOpen(false); onInvite(); }}>
              <UserPlus className="size-4" aria-hidden="true" /> {copy.invite}
            </button>
          )}
          {settings.length > 0 && (
            <>
              <p className="px-2.5 pb-1 pt-2 text-xs font-semibold text-muted">{copy.settings}</p>
              {settings.map((page) => (
                <Link key={page.id} to={page.to} role="menuitem" className={ITEM} onClick={() => setOpen(false)}>
                  <Settings className="size-4" aria-hidden="true" /> {page.label}
                </Link>
              ))}
            </>
          )}
          <button type="button" role="menuitem" className={ITEM} onClick={signOut}>
            <LogOut className="size-4" aria-hidden="true" /> {copy.signOut}
          </button>
        </div>
      )}
    </div>
  );
}
