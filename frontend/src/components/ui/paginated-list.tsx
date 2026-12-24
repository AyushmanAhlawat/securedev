import { Fragment, useCallback, useEffect, useRef, useState, type ReactNode } from "react";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Button } from "@/components/ui/button";
import { EmptyState } from "@/components/ui/empty-state";
import { LoadingState } from "@/components/ui/loading-state";
import { appConfig } from "@/config";
import type { CursorPage } from "@/api/messages";

export type PageLoader<T> = (cursor: string | null, size: number, signal: AbortSignal) => Promise<CursorPage<T>>;

/**
 * Every list (inbox, alerts, updates, activity, project channel): a panel of fixed height with its own scroll, the
 * first page (appConfig.lists.pageSize) and then "Load more" with the server's cursor — the page never grows.
 * {@code reloadKey} starts again from the first page; {@code renderItem} returns the item's {@code <li>} and may
 * replace the item (e.g. marked read).
 */
export function PaginatedList<T>(props: ListProps<T>) {
  // A new reloadKey (or page size) is a new list: it starts again from the first page.
  return <PageList<T> key={`${String(props.reloadKey ?? "")}:${props.pageSize ?? ""}`} {...props} />;
}

type ListProps<T> = {
  load: PageLoader<T>;
  itemKey: (item: T) => string | number;
  renderItem: (item: T, replace: (next: T) => void) => ReactNode;
  labels: { list: string; loading: string; empty: string; loadMore: string; loadingMore: string };
  reloadKey?: unknown;
  maxHeight?: string;
  pageSize?: number;
  header?: ReactNode;
};

function PageList<T>({ load, itemKey, renderItem, labels, maxHeight = appConfig.lists.panelMaxHeight,
  pageSize = appConfig.lists.pageSize, header }: ListProps<T>) {
  const [items, setItems] = useState<T[] | null>(null);
  const [cursor, setCursor] = useState<string | null>(null);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const latestLoad = useRef(load);
  useEffect(() => {
    latestLoad.current = load;
  });

  useEffect(() => {
    const controller = new AbortController();
    latestLoad.current(null, pageSize, controller.signal)
      .then((page) => { setItems(page.items); setCursor(page.nextCursor); })
      .catch((failure: unknown) => { if (!controller.signal.aborted) { setItems([]); setError(failure); } });
    return () => controller.abort();
  }, [pageSize]);

  const loadMore = useCallback(async () => {
    if (!cursor) return;
    setLoadingMore(true);
    setError(null);
    try {
      const page = await latestLoad.current(cursor, pageSize, new AbortController().signal);
      setItems((current) => {
        const seen = new Set((current ?? []).map(itemKey));
        return [...(current ?? []), ...page.items.filter((item) => !seen.has(itemKey(item)))];
      });
      setCursor(page.nextCursor);
    } catch (failure) {
      setError(failure);
    } finally {
      setLoadingMore(false);
    }
  }, [cursor, pageSize, itemKey]);

  const replace = (next: T) =>
    setItems((current) => current?.map((item) => (itemKey(item) === itemKey(next) ? next : item)) ?? null);

  return (
    <div className="flex min-w-0 flex-col">
      {header}
      <div className="min-w-0 overflow-y-auto overflow-x-hidden" style={{ maxHeight }} data-testid="paginated-panel">
        {error !== null && <div className="p-3"><ApiErrorNotice error={error} /></div>}
        {items === null
          ? <LoadingState label={labels.loading} />
          : items.length === 0
            ? (error === null && <EmptyState title={labels.empty} />)
            : <ul aria-label={labels.list} className="divide-y divide-line">
                {items.map((item) => <Fragment key={itemKey(item)}>{renderItem(item, replace)}</Fragment>)}
              </ul>}
        {items !== null && cursor !== null && (
          <div className="flex justify-center border-t border-line p-3">
            <Button size="sm" variant="outline" disabled={loadingMore} onClick={loadMore}>
              {loadingMore ? labels.loadingMore : labels.loadMore}
            </Button>
          </div>
        )}
      </div>
    </div>
  );
}
