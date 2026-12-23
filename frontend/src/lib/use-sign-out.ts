import { useCallback } from "react";
import { useNavigate } from "react-router-dom";
import { authApi } from "@/api/auth";
import { appConfig } from "@/config";

/** Ends the session on the server (POST /auth/logout), then the sign-in page, even if the call fails. */
export function useSignOut() {
  const navigate = useNavigate();
  return useCallback(() => {
    authApi.signOut().finally(() => navigate(appConfig.routes.signIn, { replace: true }));
  }, [navigate]);
}
