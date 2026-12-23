import { useCallback, useEffect, useState } from "react";

export type ResourceState<T> = { kind: "loading" } | { kind: "failed"; failure: unknown } | { kind: "ready"; data: T };

/**
 * Loads one GET on mount (aborted on unmount), with loading / failed / ready states and a reload. A reload keeps
 * showing the data it has until the new data arrives (so notices and forms below it stay); after a failure it loads.
 */
export function useApiResource<T>(load: (signal: AbortSignal) => Promise<T>) {
  const [state, setState] = useState<ResourceState<T>>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    load(controller.signal)
      .then((data) => setState({ kind: "ready", data }))
      .catch((failure: unknown) => {
        if (!controller.signal.aborted) setState({ kind: "failed", failure });
      });
    return () => controller.abort();
  }, [load, attempt]);

  const reload = useCallback(() => {
    setState((current) => (current.kind === "ready" ? current : { kind: "loading" }));
    setAttempt((n) => n + 1);
  }, []);

  return { state, reload };
}
