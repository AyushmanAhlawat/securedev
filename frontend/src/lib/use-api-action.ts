import { useCallback, useState } from "react";

export type ActionResult<R> = { ok: true; value: R } | { ok: false };

/** Runs one API call from a form: pending flag, the last error, and an explicit ok (void calls succeed too). */
export function useApiAction<A extends unknown[], R>(action: (...args: A) => Promise<R>) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const run = useCallback(async (...args: A): Promise<ActionResult<R>> => {
    setPending(true);
    setError(null);
    try {
      return { ok: true, value: await action(...args) };
    } catch (failure) {
      setError(failure);
      return { ok: false };
    } finally {
      setPending(false);
    }
  }, [action]);

  return { run, pending, error };
}
