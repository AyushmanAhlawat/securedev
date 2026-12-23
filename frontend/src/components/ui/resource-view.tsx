import type { ReactNode } from "react";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { LoadingState } from "@/components/ui/loading-state";
import type { ResourceState } from "@/lib/use-api-resource";

/** Renders the loading and error states of a resource; the page renders the data (and its own empty state). */
export function ResourceView<T>({ state, loadingLabel, retryLabel, onRetry, children }: {
  state: ResourceState<T>;
  loadingLabel: string;
  retryLabel: string;
  onRetry: () => void;
  children: (data: T) => ReactNode;
}) {
  if (state.kind === "loading") return <LoadingState label={loadingLabel} />;
  if (state.kind === "failed") {
    return (
      <div className="flex flex-col gap-3 p-5">
        <ApiErrorNotice error={state.failure} />
        <Button variant="outline" className="self-start" onClick={onRetry}>{retryLabel}</Button>
      </div>
    );
  }
  return <>{children(state.data)}</>;
}
