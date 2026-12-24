import { useCallback, useState } from "react";
import { useSearchParams } from "react-router-dom";
import { messagesApi, type InboxItem, type InboxTab, type Message, type Mutes } from "@/api/messages";
import { ComposeDialog, type ComposePreset } from "@/components/messages/compose-dialog";
import { MessageRow } from "@/components/messages/message-row";
import { AppLayout } from "@/components/layout/app-layout";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { Notice } from "@/components/ui/notice";
import { PaginatedList } from "@/components/ui/paginated-list";
import { Tabs, type TabItem } from "@/components/ui/tabs";
import { MESSAGES_COPY as copy } from "@/data/messages-copy";
import { useSignedIn } from "@/lib/signed-in-context";
import { useApiResource } from "@/lib/use-api-resource";
import { useUnreadMessages } from "@/lib/use-unread-messages";

const LEVEL_TABS: InboxTab[] = ["ALL", "CRITICAL", "IMPORTANT", "INFO"];
const PROJECT_TAB = "project:";

const listLabels = (empty: string) => ({ list: copy.list, loading: copy.loading, empty, loadMore: copy.loadMore,
  loadingMore: copy.loadingMore });

/**
 * /inbox (Feature M): tabs All / Critical / Important / Info / Sent with unread badges, then one tab per project
 * channel (the strip scrolls sideways when they do not fit). System alerts are part of it (the old /alerts).
 */
export function InboxPage() {
  const { me } = useSignedIn();
  const [searchParams, setSearchParams] = useSearchParams();
  const { counts, setCounts, refresh } = useUnreadMessages();
  const options = useApiResource(useCallback((signal: AbortSignal) => messagesApi.composeOptions(signal), []));
  const mutes = useApiResource(useCallback((signal: AbortSignal) => messagesApi.mutes(signal), []));
  const [composing, setComposing] = useState<ComposePreset | null>(null);
  const [reloadKey, setReloadKey] = useState(0);
  const [notice, setNotice] = useState<string | null>(null);

  const projects = options.state.kind === "ready" ? options.state.data.projects : [];
  const mutesNow: Mutes = mutes.state.kind === "ready" ? mutes.state.data : { projectIds: [], senderIds: [] };
  const tabs: TabItem[] = [
    ...LEVEL_TABS.map((tab) => ({ id: tab, label: copy.tabs[tab]!, badge: badgeOf(tab) })),
    { id: "SENT", label: copy.tabs.SENT! },
    ...projects.map((project) => ({ id: `${PROJECT_TAB}${project.projectId}`, label: copy.channelTab(project.name) })),
  ];
  const requested = searchParams.get("tab") ?? "ALL";
  const active = tabs.some((tab) => tab.id === requested) ? requested : "ALL";

  function badgeOf(tab: InboxTab) {
    return tab === "ALL" ? counts.all : tab === "CRITICAL" ? counts.critical : tab === "IMPORTANT" ? counts.important : counts.info;
  }

  const onCopyBlocked = (limit: number) => setNotice(copy.copyBlocked(limit));

  async function toggleMute(kind: "project" | "sender", targetId: number, muted: boolean) {
    await (muted ? messagesApi.unmute(kind, targetId) : messagesApi.mute(kind, targetId));
    mutes.reload();
  }

  const senderActions = (senderId: number | null, senderName: string, messageId: number | null) => {
    if (senderId === null || senderId === me.user.userAccountId) return null;
    const muted = mutesNow.senderIds.includes(senderId);
    return (
      <>
        {messageId !== null && (
          <Button size="sm" variant="ghost" onClick={() => setComposing({ replyTo: { messageId, senderId, senderName } })}>
            {copy.reply}
          </Button>
        )}
        <Button size="sm" variant="ghost" onClick={() => toggleMute("sender", senderId, muted)}>
          {muted ? copy.unmuteSender(senderName) : copy.muteSender(senderName)}
        </Button>
      </>
    );
  };

  const projectId = active.startsWith(PROJECT_TAB) ? Number(active.slice(PROJECT_TAB.length)) : null;
  const projectMuted = projectId !== null && mutesNow.projectIds.includes(projectId);

  return (
    <AppLayout>
      <div className="mb-6 flex flex-wrap items-end gap-4">
        <div className="min-w-0 flex-1">
          <h1 className="text-2xl font-bold tracking-tight">{copy.title}</h1>
          <p className="mt-1 text-sm text-muted">{copy.subtitle}</p>
        </div>
        {LEVEL_TABS.includes(active as InboxTab) && badgeOf(active as InboxTab) > 0 && (
          <Button variant="outline" onClick={async () => { setCounts(await messagesApi.markTabRead(active as InboxTab)); setReloadKey((n) => n + 1); }}>
            {copy.markTabRead}
          </Button>
        )}
        <Button onClick={() => setComposing(projectId !== null ? { audience: "PROJECT", projectId } : {})}>{copy.compose}</Button>
      </div>
      {notice && <div className="mb-4"><Notice tone="warn">{notice}</Notice></div>}
      <Card className="min-w-0 overflow-hidden">
        <Tabs label={copy.tabsLabel} tabs={tabs} active={active} onChange={(id) => setSearchParams({ tab: id })}>
          {active === "SENT" ? (
            <PaginatedList<Message> key="sent" reloadKey={reloadKey} labels={listLabels(copy.empty.SENT!)}
                                    load={(cursor, size, signal) => messagesApi.sent(cursor, size, signal)}
                                    itemKey={(message) => message.messageId}
                                    renderItem={(message) => (
                                      <MessageRow level={message.level} title={message.subject} body={message.body}
                                                  sender={message.sender} createdAt={message.createdAt} audience={message.audience}
                                                  copyLineLimit={message.copyLineLimit} watermark={message.watermark}
                                                  onCopyBlocked={onCopyBlocked} />)} />
          ) : projectId !== null ? (
            <PaginatedList<Message> key={active} reloadKey={reloadKey} labels={listLabels(copy.empty.CHANNEL!)}
                                    header={(
                                      <div className="flex flex-wrap items-center gap-2 border-b border-line px-5 py-2 text-sm text-muted">
                                        <span className="min-w-0 flex-1">{copy.muteHint}</span>
                                        <Button size="sm" variant="ghost" onClick={() => toggleMute("project", projectId, projectMuted)}>
                                          {projectMuted ? copy.unmuteProject : copy.muteProject}
                                        </Button>
                                      </div>
                                    )}
                                    load={(cursor, size, signal) => messagesApi.channel(projectId, cursor, size, signal)}
                                    itemKey={(message) => message.messageId}
                                    renderItem={(message) => (
                                      <MessageRow level={message.level} title={message.subject} body={message.body}
                                                  sender={message.sender} createdAt={message.createdAt}
                                                  copyLineLimit={message.copyLineLimit} watermark={message.watermark}
                                                  onCopyBlocked={onCopyBlocked}
                                                  actions={senderActions(message.sender?.userId ?? null,
                                                    message.sender?.name ?? copy.formerMember, null)} />)} />
          ) : (
            <PaginatedList<InboxItem> key={active} reloadKey={reloadKey} labels={listLabels(copy.empty[active] ?? copy.empty.ALL!)}
                                      load={(cursor, size, signal) => messagesApi.inbox(active as InboxTab, cursor, size, signal)}
                                      itemKey={(item) => item.itemId}
                                      renderItem={(item, replace) => (
                                        <MessageRow level={item.level} title={item.title} body={item.body} sender={item.sender}
                                                    createdAt={item.createdAt} read={item.read} link={item.link}
                                                    audience={item.audience} copyLineLimit={item.copyLineLimit}
                                                    watermark={item.watermark} onCopyBlocked={onCopyBlocked}
                                                    actions={(
                                                      <>
                                                        {!item.read && (
                                                          <Button size="sm" variant="ghost" onClick={async () => {
                                                            setCounts(await messagesApi.markRead(item.itemId));
                                                            replace({ ...item, read: true });
                                                          }}>{copy.markRead}</Button>
                                                        )}
                                                        {item.kind === "MESSAGE" && senderActions(item.sender?.userId ?? null,
                                                          item.sender?.name ?? copy.formerMember, item.messageId)}
                                                      </>
                                                    )} />)} />
          )}
        </Tabs>
      </Card>
      {composing !== null && (
        <ComposeDialog open preset={composing} onClose={() => setComposing(null)}
                       onSent={() => { setComposing(null); setNotice(copy.dialog.sent); setReloadKey((n) => n + 1); void refresh(); }} />
      )}
    </AppLayout>
  );
}
