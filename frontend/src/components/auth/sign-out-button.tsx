import { LogOut } from "lucide-react";
import { Button } from "@/components/ui/button";
import { MENU_COPY } from "@/data/team-copy";
import { useSignOut } from "@/lib/use-sign-out";

/** Ends the session on the server, then the sign-in page (onboarding pages). */
export function SignOutButton() {
  const signOut = useSignOut();
  return (
    <Button variant="ghost" size="icon" aria-label={MENU_COPY.signOut} onClick={signOut}>
      <LogOut />
    </Button>
  );
}
