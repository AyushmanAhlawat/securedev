import { useCallback, useEffect, useState } from "react";

export type ResourceState<T> = { kind: "loading" } | { kind: "failed"; failure: unknown } | { kind: "ready"; data: T };

/** Loads one GET on mount (aborted on unmount), with loading / failed / ready states and a reload. */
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
    setState({ kind: "loading" });
    setAttempt((n) => n + 1);
  }, []);

  return { state, reload };
}
