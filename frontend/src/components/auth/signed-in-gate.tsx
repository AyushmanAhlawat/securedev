import { useCallback, useEffect, useMemo, useState } from "react";
import { Navigate, Outlet, useLocation } from "react-router-dom";
import { ApiError } from "@/api/client";
import { sessionApi, type Me } from "@/api/session";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { LoadingState } from "@/components/ui/loading-state";
import { appConfig } from "@/config";
import { ONBOARDING_COPY } from "@/data/onboarding-copy";
import { redirectFor } from "@/lib/onboarding-route";
import { SignedInContext } from "@/lib/signed-in-context";

type GateState = { kind: "checking" } | { kind: "signed-out" } | { kind: "failed"; failure: unknown } | { kind: "ready"; me: Me };

/**
 * The one guard of every signed-in route: GET /api/v1/me first. Signed out → sign-in page. Onboarding not finished →
 * its step, whatever URL was typed (the server refuses project data too). Nothing inside renders before that.
 */
export function SignedInGate() {
  const location = useLocation();
  const [state, setState] = useState<GateState>({ kind: "checking" });

  // GET /me and the state it leads to; used on mount and after each onboarding step (refresh).
  const load = useCallback((signal?: AbortSignal) => sessionApi.me(signal)
    .then((me) => setState({ kind: "ready", me }))
    .catch((failure: unknown) => {
      if (signal?.aborted) return;
      setState(failure instanceof ApiError && failure.status === 401 ? { kind: "signed-out" } : { kind: "failed", failure });
    }), []);

  useEffect(() => {
    const controller = new AbortController();
    load(controller.signal);
    return () => controller.abort();
  }, [load]);

  const signedIn = useMemo(() => (state.kind === "ready" ? { me: state.me, refresh: () => load() } : null), [state, load]);

  if (state.kind === "signed-out") {
    return <Navigate to={appConfig.routes.signIn} replace state={{ from: location.pathname }} />;
  }
  if (state.kind === "checking") return <LoadingState label={ONBOARDING_COPY.checking} fullScreen />;
  if (state.kind === "failed") {
    return (
      <div className="mx-auto flex min-h-screen max-w-sm flex-col justify-center gap-4 px-6">
        <ApiErrorNotice error={state.failure} />
        <Button variant="outline" onClick={() => { setState({ kind: "checking" }); void load(); }}>{ONBOARDING_COPY.retry}</Button>
      </div>
    );
  }
  const redirect = redirectFor(state.me, location.pathname);
  if (redirect) return <Navigate to={redirect} replace />;
  return (
    <SignedInContext.Provider value={signedIn}>
      <Outlet />
    </SignedInContext.Provider>
  );
}
