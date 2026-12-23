import { useCallback, useState } from "react";
import { profileApi, type UserSession } from "@/api/profile";
import { ApiErrorNotice } from "@/components/auth/api-error-notice";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { ConfirmDialog } from "@/components/ui/confirm-dialog";
import { DataTable } from "@/components/ui/data-table";
import { Notice } from "@/components/ui/notice";
import { ResourceView } from "@/components/ui/resource-view";
import { timeAgo } from "@/data/home-copy";
import { PROFILE_COPY } from "@/data/settings-copy";
import { useApiAction } from "@/lib/use-api-action";
import { useApiResource } from "@/lib/use-api-resource";

const copy = PROFILE_COPY.sessions;

/** The member's own sign-in sessions: where, how, since when; sign out one, or every other one. */
export function SessionsList() {
  const { state, reload } = useApiResource(useCallback((signal: AbortSignal) => profileApi.sessions(signal), []));
  const action = useApiAction(async (work: () => Promise<unknown>) => work());
  const [ending, setEnding] = useState<UserSession | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  async function endOthers() {
    setNotice(null);
    const result = await action.run(() => profileApi.endOtherSessions());
    if (result.ok) {
      setNotice(copy.signedOutOthers((result.value as { endedSessions: number }).endedSessions));
      reload();
    }
  }

  async function endOne() {
    if (!ending) return;
    const result = await action.run(() => profileApi.endSession(ending.sessionId));
    if (result.ok) {
      setEnding(null);
      reload();
    }
  }

  return (
    <ResourceView state={state} loadingLabel={copy.loading} retryLabel={PROFILE_COPY.retry} onRetry={reload}>
      {(sessions) => (
        <div className="space-y-4">
          {notice && <Notice tone="ok">{notice}</Notice>}
          {!ending && <ApiErrorNotice error={action.error} />}
          <DataTable caption={copy.title} rows={sessions} rowKey={(session) => session.sessionId} columns={[
            { id: "browser", header: copy.columns.browser, cell: (session) => (
              <span className="flex flex-wrap items-center gap-2">
                <span className="[overflow-wrap:anywhere]">{session.userAgent ?? copy.unknownBrowser}</span>
                {session.current && <Badge variant="soft">{copy.current}</Badge>}
              </span>) },
            { id: "method", header: copy.columns.method, cell: (session) => copy.methods[session.signInMethod] ?? session.signInMethod },
            { id: "started", header: copy.columns.started, cell: (session) => timeAgo(session.createdAt) },
            { id: "lastSeen", header: copy.columns.lastSeen, cell: (session) => (session.lastSeenAt ? timeAgo(session.lastSeenAt) : "") },
            { id: "actions", header: copy.columns.actions, className: "text-right", cell: (session) => session.current ? null : (
              <Button size="sm" variant="ghost" onClick={() => setEnding(session)}>{copy.revoke}</Button>) },
          ]} />
          {sessions.some((session) => !session.current) && (
            <Button variant="outline" disabled={action.pending} onClick={endOthers}>{copy.signOutOthers}</Button>
          )}
          <ConfirmDialog open={ending !== null} title={copy.confirmTitle} body={copy.confirmBody} confirmLabel={copy.revoke}
                         cancelLabel={PROFILE_COPY.cancel} pending={action.pending} error={action.error}
                         onConfirm={endOne} onCancel={() => setEnding(null)} />
        </div>
      )}
    </ResourceView>
  );
}
