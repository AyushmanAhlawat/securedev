import { useEffect, useState } from "react";
import { Navigate, Outlet, useLocation } from "react-router-dom";
import { ApiError } from "@/api/client";
import { sessionApi } from "@/api/session";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { AUTH_MESSAGES } from "@/data/auth-copy";
import { appConfig } from "@/config";

type SessionState = "checking" | "signed-in" | "signed-out" | { failure: unknown };

/** Guards the signed-in pages: GET /me first; 401 → the sign-in page (and back here afterwards). */
export function RequireSession() {
  const location = useLocation();
  const [state, setState] = useState<SessionState>("checking");
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    sessionApi.me(controller.signal)
      .then(() => setState("signed-in"))
      .catch((failure: unknown) => {
        if (controller.signal.aborted) return;
        setState(failure instanceof ApiError && failure.status === 401 ? "signed-out" : { failure });
      });
    return () => controller.abort();
  }, [attempt]);

  if (state === "signed-in") return <Outlet />;
  if (state === "signed-out") {
    return <Navigate to={appConfig.routes.signIn} replace state={{ from: location.pathname }} />;
  }
  return (
    <div className="mx-auto flex min-h-screen max-w-sm flex-col justify-center gap-4 px-6">
      {state === "checking"
        ? <p className="text-center text-sm text-muted">{AUTH_MESSAGES.checkingSession}</p>
        : <>
            <ApiErrorNotice error={state.failure} />
            <Button variant="outline" onClick={() => { setState("checking"); setAttempt((n) => n + 1); }}>Try again</Button>
          </>}
    </div>
  );
}
