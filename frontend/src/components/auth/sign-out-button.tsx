import { LogOut } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { Button } from "@/components/ui/button";
import { appConfig } from "@/config";

/** Ends the session on the server (POST /auth/logout), then the sign-in page — even if the call fails. */
export function SignOutButton() {
  const navigate = useNavigate();
  return (
    <Button variant="ghost" size="icon" aria-label="Sign out"
            onClick={() => authApi.signOut().finally(() => navigate(appConfig.routes.signIn, { replace: true }))}>
      <LogOut />
    </Button>
  );
}
