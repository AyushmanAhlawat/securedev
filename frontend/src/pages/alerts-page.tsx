import { useCallback, useEffect, useState } from "react";
import { alertsApi, type Alert, type AlertSeverity } from "@/api/alerts";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { AlertItem } from "@/components/home/alert-item";
import { AppLayout } from "@/components/layout/app-layout";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { EmptyState } from "@/components/ui/empty-state";
import { LoadingState } from "@/components/ui/loading-state";
import { Select } from "@/components/ui/select";
import { ALERTS_COPY as copy } from "@/data/home-copy";

const SEVERITIES: AlertSeverity[] = ["CRITICAL", "WARNING", "INFO"];

/** /alerts: every alert of the last 90 days, filter by severity and unread, page back, mark read. */
export function AlertsPage() {
  const [severity, setSeverity] = useState<AlertSeverity | "">("");
  const [unreadOnly, setUnreadOnly] = useState(false);
  const [items, setItems] = useState<Alert[] | null>(null);
  const [nextBeforeId, setNextBeforeId] = useState<number | null>(null);
  const [error, setError] = useState<unknown>(null);

  const load = useCallback(async (beforeId: number | null) => {
    setError(null);
    try {
      const page = await alertsApi.list({ beforeId, limit: 30, unreadOnly, severities: severity ? [severity] : undefined });
      setItems((current) => (beforeId ? [...(current ?? []), ...page.items] : page.items));
      setNextBeforeId(page.nextBeforeId);
    } catch (failure) {
      setError(failure);
    }
  }, [severity, unreadOnly]);

  useEffect(() => {
    let current = true;
    alertsApi.list({ limit: 30, unreadOnly, severities: severity ? [severity] : undefined })
      .then((page) => { if (current) { setItems(page.items); setNextBeforeId(page.nextBeforeId); } })
      .catch((failure: unknown) => { if (current) setError(failure); });
    return () => { current = false; };
  }, [severity, unreadOnly]);

  async function markRead(alert: Alert) {
    await alertsApi.markRead(alert.alertId);
    setItems((current) => current?.map((item) => (item.alertId === alert.alertId ? { ...item, read: true } : item)) ?? null);
  }

  async function markAll() {
    await alertsApi.markAllRead();
    setItems((current) => current?.map((item) => ({ ...item, read: true })) ?? null);
  }

  return (
    <AppLayout>
      <div className="mb-6 flex flex-wrap items-end gap-4">
        <div className="min-w-0 flex-1">
          <h1 className="text-2xl font-bold tracking-tight">{copy.title}</h1>
          <p className="mt-1 text-sm text-muted">{copy.subtitle}</p>
        </div>
        <div className="w-40">
          <Select aria-label="Severity" value={severity} onChange={(event) => setSeverity(event.target.value as AlertSeverity | "")}
                  options={[{ value: "", label: copy.severityAll }, ...SEVERITIES.map((value) => ({ value, label: copy.severities[value]! }))]} />
        </div>
        <label className="flex items-center gap-2 text-sm">
          <input type="checkbox" checked={unreadOnly} onChange={(event) => setUnreadOnly(event.target.checked)} /> {copy.unreadOnly}
        </label>
        <Button variant="outline" onClick={markAll}>{copy.markAllRead}</Button>
      </div>
      {error !== null && <div className="mb-4"><ApiErrorNotice error={error} /></div>}
      <Card className="overflow-hidden">
        {items === null
          ? <LoadingState label={copy.loading} />
          : items.length === 0
            ? <EmptyState title={copy.empty} />
            : <ul className="divide-y divide-line">{items.map((alert) => <AlertItem key={alert.alertId} alert={alert} onMarkRead={markRead} />)}</ul>}
      </Card>
      {nextBeforeId !== null && (
        <div className="mt-4 flex justify-center"><Button variant="outline" onClick={() => load(nextBeforeId)}>{copy.loadMore}</Button></div>
      )}
    </AppLayout>
  );
}
